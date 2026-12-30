package com.coc.suncode.jar.code.universal.smalltools

import android.annotation.SuppressLint
import android.os.Environment
import com.coc.suncode.core.util.fileactions.SavePath
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.fileactions.LogHelper.logAndRestart
import com.coc.suncode.jar.code.universal.GameVersion
import com.coc.suncode.jar.code.universal.InGamesVars
import com.coc.suncode.jar.ui.schema.Schema
import com.coc.suncode.jar.ui.schema.Schema.ACCOUNT_SETTINGS
import com.coc.suncode.core.util.basic.ServerShell

// Helper function: quickly get config value, trigger logAndRestart if empty
fun getConfigOrStop(key: String): String {
    return GlobalVars.configStates[key]?.value ?: logAndRestart("Failed to get config: $key")
}

// Returns the save path name (archive folder suffix) for the current account based on its game version
fun getGameFilePath(): String {
    val index = InGamesVars.currentAccountNumber
    if (getConfigOrStop(Schema.GLOBAL_SETTINGS.BATCH_CREATE_ACCOUNT.key) == "1")
        return index.toString()
    return when (InGamesVars.currentGameVersion) {
        GameVersion.CN -> getConfigOrStop("${ACCOUNT_SETTINGS.CN_PATH.key}$index")
        GameVersion.GLOBAL -> getConfigOrStop("${ACCOUNT_SETTINGS.GLOBAL_PATH.key}$index")
        // PRIVATE and any future versions do not have a configured save path
        else -> ""
    }
}

/** Validate the complete archive before any action that could interrupt the current game. */
@SuppressLint("SdCardPath")
suspend fun writeGameFilesCore(
    packageName: String, savePathName: String, folderName: String, subDirs: List<String>, killGame: Boolean = true
): Boolean {
    require(packageName.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")))
    require(folderName in setOf("sunCNGameSave", "sunGlobalGameSave"))
    require(subDirs.distinct() == subDirs && subDirs.all { it == "shared_prefs" || it == "databases" })
    // Validate the archive component before passing any command to the root server.
    if (!SavePath.isValid(savePathName)) { ShowMessage("存档名无效"); return false }
    val sdPath = Environment.getExternalStorageDirectory().path
    val sourceDir = "$sdPath/sunFiles/$folderName/$savePathName"

    // Validate every source before clearing any destination, including empty save directories.
    if (subDirs.isEmpty() || subDirs.any { !ServerShell.exec("[ -d \"$sourceDir/$it\" ]").isSuccess }) {
        ShowMessage("存档文件不存在：$sourceDir\n即将跳过当前账号")
        return false
    }
    ShowMessage("写入存档文件中，路径：$sourceDir")
    // Manual login may target a different package from the last running account.
    if (killGame && !ServerShell.exec("am force-stop $packageName").isSuccess) {
        ShowMessage("关闭游戏失败，未写入存档", isChecking = false)
        return false
    }
    val copied = ServerShell.exec(restoreCommand(sourceDir, "/data/data/$packageName", subDirs))
    if (!copied.isSuccess) {
        ShowMessage("存档写入失败，请检查存档及 Root 权限；已取消上号", isChecking = false)
    }
    return copied.isSuccess
}

/** Stage every directory on the destination filesystem. Never delete the live save before copying. */
internal fun restoreCommand(source: String, target: String, directories: List<String>): String {
    val copies = directories.joinToString("\n") { dir ->
        """mkdir "${'$'}work/new/$dir" && cp -R "$source/$dir/." "${'$'}work/new/$dir/" || exit 12"""
    }
    // On a failed rename, retain the backup if rollback itself fails. The parent is private.
    return """
        cd "$target" || exit 10
        owner=${'$'}(stat -c '%u:%g' .) || exit 10
        work=${'$'}(mktemp -d .sun-restore.XXXXXX) || exit 11
        trap 'rm -rf "${'$'}work"' EXIT
        mkdir "${'$'}work/new" "${'$'}work/old" || exit 11
        $copies
        [ -z "${'$'}(find "${'$'}work/new" -type l -print)" ] || exit 13
        chown -R "${'$'}owner" "${'$'}work/new" && chmod -R u+rwX,go-rwx "${'$'}work/new" || exit 13
        rollback() {
            trap - EXIT
            for dir in ${directories.joinToString(" ")}; do
                if [ ! -e "${'$'}work/new/${'$'}dir" ]; then
                    mv "${'$'}dir" "${'$'}work/new/${'$'}dir" || exit 16
                fi
                if [ -e "${'$'}work/old/${'$'}dir" ]; then
                    mv "${'$'}work/old/${'$'}dir" "${'$'}dir" || exit 16
                fi
            done
            rm -rf "${'$'}work"
            exit 15
        }
        trap rollback EXIT
        for dir in ${directories.joinToString(" ")}; do
            if [ -e "${'$'}dir" ]; then mv "${'$'}dir" "${'$'}work/old/${'$'}dir" || exit 14; fi
            mv "${'$'}work/new/${'$'}dir" "${'$'}dir" || exit 14
            restorecon -R "$target/${'$'}dir" || exit 14
        done
        trap - EXIT
        rm -rf "${'$'}work"
    """.trimIndent()
}
