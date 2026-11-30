package com.localflow.settings

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import com.localflow.kb.KbConfig

private val Context.store by preferencesDataStore("localflow_settings")

data class Prefs(
    val toggleMode: Boolean = false,       // false = hold-to-talk, true = tap-to-start/tap-to-stop
    val autoStop: Boolean = true,          // toggle mode: stop after 2 s of silence
    val activeModel: String = "",
    val idleUnloadSec: Int = 60,
    val maxRecordSec: Int = 60,
    val removeFillers: Boolean = true,
    val removeYouKnow: Boolean = false,
    val spokenCommands: Boolean = false,
    val endWithPeriod: Boolean = false,      // keep Whisper's full stop at the end of a dictation
    val dictionary: String = "claude code=>Claude Code",
)

object K {
    val toggleMode = booleanPreferencesKey("toggle_mode")
    val autoStop = booleanPreferencesKey("auto_stop")
    val activeModel = stringPreferencesKey("active_model")
    val idleUnloadSec = intPreferencesKey("idle_unload_sec")
    val maxRecordSec = intPreferencesKey("max_record_sec")
    val removeFillers = booleanPreferencesKey("remove_fillers")
    val removeYouKnow = booleanPreferencesKey("remove_you_know")
    val spokenCommands = booleanPreferencesKey("spoken_commands")
    val endWithPeriod = booleanPreferencesKey("end_with_period")
    val dictionary = stringPreferencesKey("dictionary")
    val kbConfig = stringPreferencesKey("kb_config")
}

object SettingsRepo {
    private val d = Prefs()

    fun flow(ctx: Context): Flow<Prefs> = ctx.applicationContext.store.data.map { p ->
        Prefs(
            toggleMode = p[K.toggleMode] ?: d.toggleMode,
            autoStop = p[K.autoStop] ?: d.autoStop,
            activeModel = p[K.activeModel] ?: d.activeModel,
            idleUnloadSec = p[K.idleUnloadSec] ?: d.idleUnloadSec,
            maxRecordSec = p[K.maxRecordSec] ?: d.maxRecordSec,
            removeFillers = p[K.removeFillers] ?: d.removeFillers,
            removeYouKnow = p[K.removeYouKnow] ?: d.removeYouKnow,
            spokenCommands = p[K.spokenCommands] ?: d.spokenCommands,
            endWithPeriod = p[K.endWithPeriod] ?: d.endWithPeriod,
            dictionary = p[K.dictionary] ?: d.dictionary,
        )
    }

    fun kbFlow(ctx: Context): Flow<KbConfig> = ctx.applicationContext.store.data.map { KbConfig.decode(it[K.kbConfig]) }
    suspend fun getKb(ctx: Context): KbConfig = kbFlow(ctx).first()
    suspend fun setKb(ctx: Context, cfg: KbConfig) { set(ctx, K.kbConfig, cfg.encode()) }

    suspend fun get(ctx: Context): Prefs = flow(ctx).first()

    suspend fun <T> set(ctx: Context, key: Preferences.Key<T>, value: T) {
        ctx.applicationContext.store.edit { it[key] = value }
    }
}
