package me.rerere.ai.provider

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock

data class CpuProfile(val threads:Int,val compact:Boolean)
private fun cores() = Runtime.getRuntime().availableProcessors().coerceIn(1,4)
internal fun profile(context:Context?, weight:DeviceWeight, hot:Boolean):CpuProfile {
    val prefs=context?.getSharedPreferences("offline-model",0)
    val choice=if (prefs?.getBoolean("quickLocal",false)==true) "auto" else prefs?.getString("performance","auto")
    val count=when {
        hot || choice=="eco" -> 2
        choice=="balanced" -> 3
        choice=="fast" -> 4
        else -> prefs?.getInt("threads-${weight.hash}", 2) ?: 2
    }
    return CpuProfile(count.coerceIn(1,cores()), prefs?.getBoolean("compact-${weight.hash}",true) ?: true)
}

suspend fun benchmarkCpu(context:Context, weight:DeviceWeight, progress:(Int)->Unit) =
    withContext(Dispatchers.IO) {
        require(weight.projector==null && weight.ready(context.noBackupFilesDir))
        DeviceProvider.lock.withLock {
            System.loadLibrary("chatllm")
            DeviceProvider.release()
            val prefs=context.getSharedPreferences("offline-model",0)
            val candidates=(minOf(2,cores())..cores()).flatMap { listOf(CpuProfile(it,false),CpuProfile(it,true)) }
            val prompt=weight.prompt(listOf(DeviceTurn("user","List the numbers from one to fifty in English.",emptyList()))).encodeToByteArray()
            val scores=mutableListOf<Pair<CpuProfile,Double>>()
            val results=mutableListOf<String>()
            val file=weight.file(context.noBackupFilesDir)
            val engine=DeviceEngine { false }
            try {
                for ((idx,c) in candidates.withIndex()) {
                    ensureActive()
                    val ram=ActivityManager.MemoryInfo()
                    context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(ram)
                    check(!ram.lowMemory && (android.os.Build.VERSION.SDK_INT<29 ||
                        (context.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: 0)<3))
                    progress(idx*100/candidates.size)
                    engine.configure(c.threads,c.compact)
                    val start=System.nanoTime()
                    val run=DeviceEngine { isActive && System.nanoTime()-start<60_000_000_000L }
                    val status=run.generate(file.path,prompt,16,0f)
                    ensureActive()
                    if(status<0 || run.tokens<4 || run.last<=run.first) continue
                    val speed=(run.tokens-1)*1e9/(run.last-run.first)
                    scores.add(c to speed)
                    results.add("%d · %s · %.1f tok/s".format(c.threads,if(c.compact)"FA + Q8" else "F16",speed))
                }
                val best=scores.maxByOrNull { it.second }?.first ?: error("CPU")
                val summary=results.joinToString("\n") { if(it==results[scores.indexOfFirst { it.first==best }]) "✓ $it" else it }
                prefs.edit().putInt("threads-${weight.hash}",best.threads)
                    .putBoolean("compact-${weight.hash}",best.compact)
                    .putFloat("speed-"+weight.hash,scores.maxOf { it.second }.toFloat())
                    .putString("bench-${weight.hash}",summary).apply()
                summary
            } finally { engine.releaseCpu() }
        }
    }

// Called only for a model the user has selected in the local provider.
suspend fun prepareLocalText(context:Context,model:Model) = withContext(Dispatchers.IO) {
    val weight=deviceCatalog.find { it.name==model.modelId } ?: return@withContext
    if (!weight.ready(context.noBackupFilesDir)) return@withContext
    val prefs=context.getSharedPreferences("offline-model",0)
    if (Hexagon.enabled.value && weight.htpEligible()) return@withContext
    val pinned=prefs.getString("pinned",null)==weight.name
    if (!pinned && weight.projector!=null) return@withContext
    if (!pinned && !prefs.getBoolean("quickLocal",false) && (prefs.getString("mode","AUTO") !in listOf("AUTO","CPU") ||
        prefs.getString("performance","auto")=="eco")) return@withContext
    val ram=ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(ram)
    if (ram.lowMemory || ram.availMem < weight.bytes*2+900000000L) return@withContext
    if (android.os.Build.VERSION.SDK_INT>=29 &&
        (context.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: 0)>=2) return@withContext
    if (!DeviceProvider.lock.tryLock()) return@withContext
    try {
        DeviceProvider.prepare(weight,context) { isActive }
    } catch (_: UnsatisfiedLinkError) {
        // Leave reporting to the explicit generation request.
    } finally { DeviceProvider.lock.unlock() }
}

// Stable across turns. A change in free RAM alone must not cause model churn.
internal fun fastestText(weights:List<DeviceWeight>, tools:Boolean, speed:(DeviceWeight)->Float): DeviceWeight? =
    weights.filter { it.projector==null && (!tools || it.family=="Qwen") }
        .sortedWith(compareByDescending<DeviceWeight> { speed(it) }
            .thenByDescending { it.family=="Qwen" && it.bytes<=600_000_000L }
            .thenBy { it.bytes }).firstOrNull()

fun automaticText(context:Context, models:List<Model>, selected:Model):Model {
    val prefs=context.getSharedPreferences("offline-model",0)
    val pin=prefs.getString("pinned",null)
    if (pin!=null) {
        val original=deviceCatalog.find { it.name==selected.modelId }
        val target=deviceCatalog.find { it.name==pin && it.ready(context.noBackupFilesDir) }
        if (target!=null && (original?.projector==null || target.projector!=null))
            return models.find { it.modelId==pin } ?: selected
        return selected
    }
    if (Hexagon.enabled.value && deviceCatalog.any { it.name==selected.modelId && it.htpEligible() }) return selected
    if (!prefs.getBoolean("quickLocal",false) ||
        deviceCatalog.none { it.name==selected.modelId && it.projector==null }) return selected
    val installed=deviceCatalog.filter { w ->
        models.any { it.modelId==w.name } && w.ready(context.noBackupFilesDir)
    }
    val best=fastestText(installed,prefs.getBoolean("localTools",false)) {
        prefs.getFloat("speed-"+it.hash,0f)
    }
    return models.firstOrNull { it.modelId==best?.name } ?: selected
}

val residentLocalModel: kotlinx.coroutines.flow.StateFlow<String?> get()=DeviceProvider.resident
fun pinLocalModel(context:Context,name:String?) {
    context.getSharedPreferences("offline-model",0).edit().putString("pinned",name).apply()
    DeviceProvider.reload(context.applicationContext)
}

object DeviceProbe {
    private external fun run():String?
    suspend fun test():String? = withContext(Dispatchers.IO) {
        if (android.os.Build.VERSION.SDK_INT<29) return@withContext null
        try {
            System.loadLibrary("chatprobe")
            run()?.trim()
        } catch (_:LinkageError) { null }
    }
}

fun hasHtpBuild(context:Context):Boolean {
    if (android.os.Build.VERSION.SDK_INT<29) return false
    val dir=java.io.File(context.applicationInfo.nativeLibraryDir)
    return java.io.File(dir,"libchathtp.so").isFile &&
        dir.list()?.any { it.startsWith("libggml-htp-v") && it.endsWith(".so") }==true
}

// Opt in per process. A faulty vendor driver must not cause a startup crash loop.
object Hexagon {
    private val diagnostics=kotlinx.coroutines.flow.MutableStateFlow("")
    val report:kotlinx.coroutines.flow.StateFlow<String> = diagnostics
    private val state=kotlinx.coroutines.flow.MutableStateFlow(false)
    val enabled:kotlinx.coroutines.flow.StateFlow<Boolean> = state
    fun disable() { state.value=false }
    suspend fun verify(context:Context):Int = withContext(Dispatchers.IO) {
        DeviceProvider.lock.withLock {
            state.value=false
            diagnostics.value=""
            if (!hasHtpBuild(context)) return@withLock 9
            val ram=ActivityManager.MemoryInfo()
            context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(ram)
            if (ram.lowMemory || (android.os.Build.VERSION.SDK_INT>=29 &&
                    (context.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: 0)>=3))
                return@withLock 10
            try {
                System.loadLibrary("chathtp")
                val probe=DeviceEngine { false }
                if (!probe.setDspDirectory(context.applicationInfo.nativeLibraryDir)) return@withLock 9
                val result=probe.testHtp()
                diagnostics.value=probe.htpReport()
                ensureActive()
                if (result==0) state.value=true
                result
            } catch (_:LinkageError) { 9 }
        }
    }
}
internal fun DeviceWeight.htpEligible()=family=="Qwen" && quant=="Q8_0" && projector==null
