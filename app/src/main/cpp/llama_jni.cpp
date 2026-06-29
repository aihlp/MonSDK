#include <android/log.h>
#include <jni.h>
#include <unistd.h>

#include <algorithm>
#include <chrono>
#include <cstdint>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>

#include "ggml-backend.h"
#include "llama.h"

namespace {

constexpr const char * TAG = "AiRuntime";
constexpr int N_CTX = 4096;
constexpr int N_BATCH = 2048;
constexpr int N_UBATCH = 512;
constexpr int MIN_THREADS = 2;
constexpr int MAX_THREADS = 4;
constexpr int THREAD_HEADROOM = 2;

std::once_flag backend_once;

struct GenerationDeadline {
    std::chrono::steady_clock::time_point deadline;
};

void log_callback(ggml_log_level level, const char * text, void *) {
    const int priority = level == GGML_LOG_LEVEL_ERROR ? ANDROID_LOG_ERROR :
                         level == GGML_LOG_LEVEL_WARN ? ANDROID_LOG_WARN :
                         ANDROID_LOG_DEBUG;
    __android_log_write(priority, TAG, text);
}

void ensure_backend() {
    std::call_once(backend_once, [] {
        llama_log_set(log_callback, nullptr);
        ggml_backend_load_all();
        llama_backend_init();
        __android_log_write(ANDROID_LOG_INFO, TAG, "llama.cpp backend initialized");
    });
}

bool abort_generation(void * data) {
    auto * deadline = static_cast<GenerationDeadline *>(data);
    const bool should_abort = deadline != nullptr && std::chrono::steady_clock::now() >= deadline->deadline;
    if (should_abort) {
        __android_log_write(ANDROID_LOG_WARN, TAG, "aborting generation after timeout");
    }
    return should_abort;
}

std::string to_string(JNIEnv * env, jstring value) {
    if (value == nullptr) return "";
    const char * chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) throw std::runtime_error("Unable to read Java string");
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

void throw_illegal_state(JNIEnv * env, const std::string & message) {
    jclass clazz = env->FindClass("java/lang/IllegalStateException");
    if (clazz != nullptr) {
        env->ThrowNew(clazz, message.c_str());
    }
}

jstring utf8_to_jstring(JNIEnv * env, const std::string & value) {
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(value.size()));
    if (bytes == nullptr) return nullptr;
    env->SetByteArrayRegion(
            bytes,
            0,
            static_cast<jsize>(value.size()),
            reinterpret_cast<const jbyte *>(value.data()));

    jclass string_class = env->FindClass("java/lang/String");
    jclass standard_charsets_class = env->FindClass("java/nio/charset/StandardCharsets");
    if (string_class == nullptr || standard_charsets_class == nullptr) return nullptr;
    jfieldID utf8_field = env->GetStaticFieldID(
            standard_charsets_class,
            "UTF_8",
            "Ljava/nio/charset/Charset;");
    if (utf8_field == nullptr) return nullptr;
    jobject utf8 = env->GetStaticObjectField(standard_charsets_class, utf8_field);
    jmethodID ctor = env->GetMethodID(
            string_class,
            "<init>",
            "([BLjava/nio/charset/Charset;)V");
    if (ctor == nullptr || utf8 == nullptr) return nullptr;
    return static_cast<jstring>(env->NewObject(string_class, ctor, bytes, utf8));
}

int choose_threads() {
    const long cores = sysconf(_SC_NPROCESSORS_ONLN);
    const int available = cores > 0 ? static_cast<int>(cores) - THREAD_HEADROOM : MIN_THREADS;
    return std::max(MIN_THREADS, std::min(MAX_THREADS, available));
}

std::vector<llama_token> tokenize(const llama_vocab * vocab, const std::string & text, bool add_special) {
    int32_t count = llama_tokenize(
            vocab,
            text.c_str(),
            static_cast<int32_t>(text.size()),
            nullptr,
            0,
            add_special,
            true);
    if (count == INT32_MIN) throw std::runtime_error("Prompt tokenization overflow");
    if (count < 0) count = -count;

    std::vector<llama_token> tokens(static_cast<size_t>(count));
    const int32_t written = llama_tokenize(
            vocab,
            text.c_str(),
            static_cast<int32_t>(text.size()),
            tokens.data(),
            static_cast<int32_t>(tokens.size()),
            add_special,
            true);
    if (written < 0) throw std::runtime_error("Prompt tokenization failed");
    tokens.resize(static_cast<size_t>(written));
    return tokens;
}

std::string token_piece(const llama_vocab * vocab, llama_token token) {
    std::vector<char> buffer(256);
    int32_t length = llama_token_to_piece(vocab, token, buffer.data(), static_cast<int32_t>(buffer.size()), 0, true);
    if (length < 0) {
        buffer.resize(static_cast<size_t>(-length));
        length = llama_token_to_piece(vocab, token, buffer.data(), static_cast<int32_t>(buffer.size()), 0, true);
    }
    if (length < 0) throw std::runtime_error("Unable to detokenize sampled token");
    return std::string(buffer.data(), static_cast<size_t>(length));
}

bool has_complete_json_object(const std::string & text) {
    const size_t start = text.find('{');
    if (start == std::string::npos) return false;
    int depth = 0;
    bool in_string = false;
    bool escaped = false;
    for (size_t i = start; i < text.size(); ++i) {
        const char c = text[i];
        if (escaped) {
            escaped = false;
            continue;
        }
        if (c == '\\' && in_string) {
            escaped = true;
            continue;
        }
        if (c == '"') {
            in_string = !in_string;
            continue;
        }
        if (in_string) continue;
        if (c == '{') {
            ++depth;
        } else if (c == '}') {
            --depth;
            if (depth == 0) return true;
        }
    }
    return false;
}

void decode_batch(llama_context * ctx, llama_batch batch, int token_index_for_log) {
    __android_log_print(ANDROID_LOG_INFO, TAG, "decode begin token_index=%d batch_tokens=%d", token_index_for_log, batch.n_tokens);
    if (llama_decode(ctx, batch) != 0) {
        throw std::runtime_error("llama_decode failed");
    }
    __android_log_print(ANDROID_LOG_INFO, TAG, "decode end token_index=%d", token_index_for_log);
}

void decode_prompt(llama_context * ctx, std::vector<llama_token> & prompt_tokens) {
    const int32_t max_batch = static_cast<int32_t>(llama_n_batch(ctx));
    if (max_batch <= 0) throw std::runtime_error("Invalid llama.cpp batch size");

    int32_t offset = 0;
    int chunk_index = 0;
    while (offset < static_cast<int32_t>(prompt_tokens.size())) {
        const int32_t remaining = static_cast<int32_t>(prompt_tokens.size()) - offset;
        const int32_t chunk_size = std::min(max_batch, remaining);
        llama_batch batch = llama_batch_get_one(prompt_tokens.data() + offset, chunk_size);
        __android_log_print(
                ANDROID_LOG_INFO,
                TAG,
                "prompt decode chunk=%d offset=%d batch_tokens=%d",
                chunk_index,
                offset,
                chunk_size);
        decode_batch(ctx, batch, offset);
        offset += chunk_size;
        ++chunk_index;
    }
}

std::string generate_impl(
        const std::string & model_path,
        const std::string & prompt,
        const std::string & grammar,
        int max_tokens,
        float temperature,
        int64_t timeout_millis) {
    if (model_path.empty()) throw std::runtime_error("Model path is empty");
    if (prompt.empty()) throw std::runtime_error("Prompt is empty");
    if (max_tokens <= 0) throw std::runtime_error("maxTokens must be positive");

    ensure_backend();
    GenerationDeadline deadline {
            std::chrono::steady_clock::now() + std::chrono::milliseconds(std::max<int64_t>(timeout_millis, 1000))
    };
    const auto timed_out = [&] {
        return std::chrono::steady_clock::now() >= deadline.deadline;
    };

    llama_model_params model_params = llama_model_default_params();
    llama_model * model = llama_model_load_from_file(model_path.c_str(), model_params);
    if (model == nullptr) throw std::runtime_error("Unable to load GGUF model");

    llama_context * ctx = nullptr;
    llama_sampler * sampler = nullptr;

    try {
        llama_context_params ctx_params = llama_context_default_params();
        ctx_params.n_ctx = N_CTX;
        ctx_params.n_batch = N_BATCH;
        ctx_params.n_ubatch = N_UBATCH;
        ctx_params.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_DISABLED;
        ctx_params.n_threads = choose_threads();
        ctx_params.n_threads_batch = ctx_params.n_threads;

        ctx = llama_init_from_model(model, ctx_params);
        if (ctx == nullptr) throw std::runtime_error("Unable to create llama.cpp context");
        llama_set_abort_callback(ctx, abort_generation, &deadline);

        const llama_vocab * vocab = llama_model_get_vocab(model);
        std::vector<llama_token> prompt_tokens = tokenize(vocab, prompt, true);
        if (prompt_tokens.empty()) throw std::runtime_error("Prompt produced no tokens");
        if (prompt_tokens.size() + static_cast<size_t>(max_tokens) >= static_cast<size_t>(llama_n_ctx(ctx))) {
            throw std::runtime_error("Prompt is too large for the local model context");
        }

        sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
        if (sampler == nullptr) throw std::runtime_error("Unable to create sampler");
        if (!grammar.empty()) {
            llama_sampler * grammar_sampler = llama_sampler_init_grammar(vocab, grammar.c_str(), "root");
            if (grammar_sampler == nullptr) throw std::runtime_error("GBNF grammar parsing failed");
            llama_sampler_chain_add(sampler, grammar_sampler);
            llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
        } else {
            llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
            llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.95f, 1));
            llama_sampler_chain_add(sampler, llama_sampler_init_temp(std::max(0.0f, temperature)));
            llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
        }
        std::string output;
        output.reserve(static_cast<size_t>(max_tokens) * 4);
        __android_log_print(
                ANDROID_LOG_INFO,
                TAG,
                "generation started prompt_tokens=%zu max_tokens=%d n_ctx=%u n_batch=%u timeout_ms=%lld",
                prompt_tokens.size(),
                max_tokens,
                llama_n_ctx(ctx),
                llama_n_batch(ctx),
                static_cast<long long>(timeout_millis));
        decode_prompt(ctx, prompt_tokens);

        for (int generated = 0; generated < max_tokens; ++generated) {
            if (timed_out()) throw std::runtime_error("Local generation timed out");

            llama_token token = llama_sampler_sample(sampler, ctx, -1);
            if (generated < 8 || generated % 8 == 7) {
                __android_log_print(ANDROID_LOG_INFO, TAG, "sampled token_index=%d token=%d", generated, token);
            }
            if (llama_vocab_is_eog(vocab, token)) break;

            const std::string piece = token_piece(vocab, token);
            output += piece;
            if (generated < 8 || generated % 8 == 7) {
                __android_log_print(ANDROID_LOG_INFO, TAG, "piece token_index=%d piece_bytes=%zu output_bytes=%zu", generated, piece.size(), output.size());
            }
            if (has_complete_json_object(output)) {
                __android_log_print(ANDROID_LOG_INFO, TAG, "generation finished after complete JSON tokens=%d bytes=%zu", generated + 1, output.size());
                break;
            }

            llama_batch batch = llama_batch_get_one(&token, 1);
            if (timed_out()) throw std::runtime_error("Local generation timed out");
            if (generated < max_tokens - 1) {
                decode_batch(ctx, batch, generated + 1);
            }
        }
        __android_log_print(ANDROID_LOG_INFO, TAG, "generation returning bytes=%zu", output.size());

        llama_sampler_free(sampler);
        llama_free(ctx);
        llama_model_free(model);
        return output;
    } catch (...) {
        if (sampler != nullptr) llama_sampler_free(sampler);
        if (ctx != nullptr) llama_free(ctx);
        llama_model_free(model);
        throw;
    }
}

} // namespace

extern "C"
JNIEXPORT jstring JNICALL
Java_com_medmonitoring_core_ai_AndroidLlamaRuntime_nativeGenerate(
        JNIEnv * env,
        jobject,
        jstring modelPath,
        jstring prompt,
        jstring grammar,
        jint maxTokens,
        jfloat temperature,
        jlong timeoutMillis) {
    try {
        const std::string result = generate_impl(
                to_string(env, modelPath),
                to_string(env, prompt),
                to_string(env, grammar),
                static_cast<int>(maxTokens),
                static_cast<float>(temperature),
                static_cast<int64_t>(timeoutMillis));
        return utf8_to_jstring(env, result);
    } catch (const std::exception & error) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "%s", error.what());
        throw_illegal_state(env, error.what());
        return nullptr;
    } catch (...) {
        __android_log_write(ANDROID_LOG_ERROR, TAG, "Unknown llama.cpp runtime error");
        throw_illegal_state(env, "Unknown llama.cpp runtime error");
        return nullptr;
    }
}
