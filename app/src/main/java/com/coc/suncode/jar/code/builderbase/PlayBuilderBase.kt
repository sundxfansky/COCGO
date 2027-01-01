package com.coc.suncode.jar.code.builderbase

import com.coc.suncode.jar.features.FeatureRuntime
import com.coc.suncode.jar.code.universal.smalltools.enterBuilderBase
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.runWorldSteps

suspend fun playBuilderBase(): Boolean = runWorldSteps(BaseType.Builder) { step ->
    when (step.id) {
        "core.enter_builder" -> enterBuilderBase(true)
        "core.check_builder" -> enterBuilderBase(false)
        else -> FeatureRuntime.run(step.feature, step.action)
    }
}
