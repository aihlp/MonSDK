package com.medmonitoring.program.pulse

import com.medmonitoring.core.analytics.ProgramRecordMapper
import com.medmonitoring.core.domain.model.AnalyticsConfig
import com.medmonitoring.core.domain.model.ProgramUiDefinition
import com.medmonitoring.core.domain.model.UniversalProgramDefinition
import com.medmonitoring.core.domain.model.UserRecord
import com.medmonitoring.core.program.GenericProgramRecordMapper
import com.medmonitoring.core.program.ProgramModuleDefinition

object PulseProgramModule : ProgramModuleDefinition {
    override val program: UniversalProgramDefinition = PulseDefinitions.program
    override val ui: ProgramUiDefinition = PulseDefinitions.ui
    override val analytics: AnalyticsConfig = PulseDefinitions.analyticsConfig
    override val recordMapper: ProgramRecordMapper<UserRecord> = GenericProgramRecordMapper(program)
}
