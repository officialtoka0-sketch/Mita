package com.mita.ai

import android.app.Application
import com.mita.ai.core.Brain
import com.mita.ai.core.MemoryStore
import com.mita.ai.core.ModelManager
import com.mita.ai.core.Settings
import com.mita.ai.core.SystemStats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MitaApp : Application() {
    lateinit var settings: Settings
    lateinit var memory: MemoryStore
    lateinit var stats: SystemStats
    lateinit var models: ModelManager
    lateinit var brain: Brain
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        com.mita.ai.core.CrashLog.install(this)
        com.mita.ai.avatar.AvatarEngine.init(this)
        settings = Settings(this)
        memory = MemoryStore(this)
        stats = SystemStats(this)
        models = ModelManager(this, settings, stats)
        brain = Brain(this)
        appScope.launch { stats.run() }
    }
}
