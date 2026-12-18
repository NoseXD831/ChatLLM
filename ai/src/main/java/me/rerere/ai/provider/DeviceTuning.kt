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
    val choice=prefs?.getString("performance","auto")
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
                    .putString("bench-${weight.hash}",summary).apply()
                summary
            } finally { engine.releaseCpu() }
        }
    }

// Called only for a model the user has selected in the local provider.
suspend fun prepareLocalText(context:Context,model:Model) = withContext(Dispatchers.IO) {
    val weight=deviceCatalog.find { it.name==model.modelId && it.projector==null } ?: return@withContext
    if (!weight.ready(context.noBackupFilesDir)) return@withContext
    val prefs=context.getSharedPreferences("offline-model",0)
    if (prefs.getString("mode","AUTO") !in listOf("AUTO","CPU") ||
        prefs.getString("performance","auto")=="eco") return@withContext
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
