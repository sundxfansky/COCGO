package com.coc.suncode.jar.code.mainbase


import com.coc.suncode.jar.code.clancapital.playClanCapital
import com.coc.suncode.jar.code.mainbase.daily.collectVillagerCommission
import com.coc.suncode.jar.code.mainbase.league.playClanLeague
import com.coc.suncode.jar.code.mainbase.league.playTournament
import com.coc.suncode.jar.features.FeatureRuntime
import com.coc.suncode.jar.code.mainbase.others.zoomSmallMainBase
import com.coc.suncode.jar.code.universal.smalltools.enterMainBase
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.runWorldSteps

suspend fun playMainBase(): Boolean = runWorldSteps(BaseType.Main) { step ->
    when (step.id) {
        "core.enter_main" -> enterMainBase()
        "core.zoom" -> { zoomSmallMainBase(); true }
        "collection.commission" -> collectVillagerCommission()
        "main_attack.tournament" -> playTournament()
        "clan.capital" -> playClanCapital()
        "clan.league" -> playClanLeague()
        else -> FeatureRuntime.run(step.feature, step.action)
    }
}
