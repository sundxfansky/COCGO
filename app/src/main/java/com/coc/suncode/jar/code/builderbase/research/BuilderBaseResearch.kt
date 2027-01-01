package com.coc.suncode.jar.code.builderbase.research

import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.jar.code.universal.InGamesVars
import com.coc.suncode.jar.code.colorschema.ColorSchema
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.buildings.WorkerAndResearch
import com.coc.suncode.jar.code.universal.buildings.PanelAccess
import com.coc.suncode.jar.code.universal.buildings.inspectSideResearch
import com.coc.suncode.jar.code.universal.VillageScreen
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.universal.clickRightBottom
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.jar.code.universal.colors.findMultiColorsUntil
import com.coc.suncode.jar.code.universal.enterMainScreen
import com.coc.suncode.jar.code.universal.smalltools.getBooleanConfigRuntime
import com.coc.suncode.jar.ui.schema.Schema
import com.coc.suncode.jar.ui.schema.details.BuilderBaseTroops


suspend fun builderBaseResearch(): Boolean {
    if (getBooleanConfigRuntime(Schema.BUILDER_BASE_SETTINGS.BUILDER_BASE_RESEARCH.key) && WorkerAndResearch.detectResearch(BaseType.Builder)) {
        val ordered = enabledBuilderTroops().map { it.value.displayName }
        if (ordered.isEmpty()) return true
        when (WorkerAndResearch.openSidePanel(BaseType.Builder, VillageScreen.RESEARCH)) {
            PanelAccess.STOP -> return enterMainScreen()
            PanelAccess.READY -> {
                val row = inspectSideResearch(BaseType.Builder, ordered) { true }
                if (row != null) ShowMessage("识别到可研究的${row.name}，侧栏升级需手动确认")
                return enterMainScreen()
            }
            PanelAccess.CLASSIC -> Unit
        }
        val research = findMultiColors(schema = MyColors.ResearchIcon, increment = 1)
            ?: findMultiColors(schema = MyColors.ResearchIcon2, increment = 1)
        if (research != null) {
            TouchActions.tap(research.x, research.y, delayTime = 600)
            TouchActions.tap(research.x, research.y + 130)//Open research tab
            val backArrow = findMultiColorsUntil(schemas = listOf(MyColors.BuilderResearchBackArrow), duration = 1000, increment = 1)
            if (backArrow != null) {
                TouchActions.tap(backArrow.x, backArrow.y, delayTime = 600)
                builderBaseCheckAllResearch()
            }
        }
    }
    return enterMainScreen()
}

internal fun enabledBuilderTroops() =
    BuilderBaseTroops.all.withIndex().filter { getBooleanConfigRuntime(it.value.key) }

suspend fun builderBaseCheckAllResearch() {
    for ((i, troop) in enabledBuilderTroops()) {
        val row = i / 6
        val col = i % 6

        val x1 = 310 + col * 140
        val y1 = if (row == 0) 460 else 600
        val x2 = x1 + 40
        val y2 = if (row == 0) 500 else 640

        val elixirIcon = findMultiColors(schema = ColorSchema.rescope(MyColors.BuilderResearchElixir, x1, y1, x2, y2), increment = 1)
        if (elixirIcon != null) {
            val resX1 = x1 - 100
            val insufficient = findMultiColors(schema = ColorSchema.rescope(MyColors.BuilderResearchInsufficientResources, resX1, y1, x1, y2), increment = 1)
            if (insufficient == null) {
                ShowMessage("账号${InGamesVars.currentAccountNumber}，开始研究 ${troop.displayName}")
                TouchActions.tap(elixirIcon.x, elixirIcon.y, delayTime = 500)
                TouchActions.tap(955, 610, delayTime = 200)
                clickRightBottom(2)
                return
            } else {
                ShowMessage("账号${InGamesVars.currentAccountNumber}，${troop.displayName} 资源不足")
            }
        }
    }
}


