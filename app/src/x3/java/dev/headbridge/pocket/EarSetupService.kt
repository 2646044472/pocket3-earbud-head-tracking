package dev.headbridge.pocket

import android.content.Context
import android.os.Binder
import android.os.Process
import android.system.Os
import java.io.File
import java.util.zip.ZipFile

/** Shell-side Shizuku user service. No caller-supplied commands, files, URLs or paths. */
class EarSetupService(private val context:Context):IEarSetup.Stub(){
    private val dir=File("/data/local/tmp/sw-x3-070")
    private val payload=listOf("run.sh","watch.sh","pilot.jar")
    private val clean=payload+listOf("pid","renew","request","watching","opened","close","closed","refused","result","stop","done")
    private fun valid()=Process.myUid()==2000 && Binder.getCallingUid()==context.applicationInfo.uid &&
        context.packageName=="dev.headbridge.pocket.local"
    private fun owned()=dir.canonicalFile==dir && dir.isDirectory && Os.lstat(dir.path).st_uid==2000 &&
        dir.listFiles()?.all{it.name in clean+"sw7" && it.canonicalFile==it && it.isFile && Os.lstat(it.path).st_uid==2000}==true &&
        File(dir,"sw7").readText().trim()=="SW7"
    override fun destroy(){if(Process.myUid()==2000)kotlin.system.exitProcess(0)}
    @Synchronized override fun prepare(minutes:Int,progress:IEarProgress):String{
        if(!valid() || minutes !in listOf(0,10,20,60))return "DENIED"
        val lock=File(dir,"upload")
        var locked=false
        var stage="STATE"
        try{
            if(!dir.exists()){
                if(!dir.mkdir())return "BUSY"
                Os.chmod(dir.path,448)
                File(dir,"sw7").writeText("SW7\n")
            }
            if(!owned() || !lock.mkdir())return "BUSY"
            locked=true
            if(File(dir,"active").exists() || File(dir,"pending").exists() || File(dir,"owned").exists())return "BUSY"
            clean.forEach { val f=File(dir,it);if(f.exists())check(f.delete()) }
            stage="BUNDLE"
            ZipFile(context.applicationInfo.sourceDir).use{zip->
                for(name in payload){
                    val f=File(dir,name)
                    check(f.createNewFile())
                    val entry=checkNotNull(zip.getEntry("assets/vela/"+name))
                    val data=zip.getInputStream(entry).use{it.readBytes()}
                    if(name.endsWith(".sh"))f.writeText(String(data,Charsets.UTF_8).replace("\r\n","\n"))
                    else f.writeBytes(data)
                    Os.chmod(f.path,256)
                }
            }
            stage="START"
            val devNull=File("/dev/null")
            val p=ProcessBuilder("/system/bin/sh","run.sh","start"+minutes)
                .directory(dir).redirectOutput(devNull)
            p.environment().apply{remove("CLASSPATH");put("PATH","/system/bin:/system/xbin");put("HOME",dir.path);put("ANDROID_DATA","/data");put("ANDROID_ROOT","/system")}
            if(minutes==0)p.environment()["VELA_SETUP_PIPE"]="1"
            else p.redirectInput(devNull).redirectError(devNull)
            val child=p.start()
            if(minutes==0)Thread({
                // Only these two inherited pipes link our own child to this
                // process. No socket, external endpoint, or shell command input.
                runCatching{
                    child.errorStream.bufferedReader(Charsets.US_ASCII).use { input->
                        child.outputStream.bufferedWriter(Charsets.US_ASCII).use { output->
                            while(true){
                                val line=input.readLine()?:break
                                if(!line.startsWith("VELA "))continue
                                val phase=line.substring(5)
                                if(phase !in setOf("status","start0","ping","prime","reconnect","prove","live"))break
                                val state=progress.step(phase)
                                if(!state.matches(Regex("[a-z]{1,16}")))break
                                output.write(state);output.newLine();output.flush()
                                if(phase=="live")break
                            }
                        }
                    }
                }
            },"Vela-progress").apply{isDaemon=true;start()}
            repeat(32){
                if(File(dir,"active").isDirectory || File(dir,"done").isFile)return "OK"
                if(!child.isAlive)return "START"
                Thread.sleep(100)
            }
            return "START"
        }catch(e:Exception){android.util.Log.w("VelaSetup",stage+" "+e.javaClass.simpleName);return stage}
        finally{if(locked)lock.delete()}
    }
    override fun report():String{
        if(!valid())return "DENIED"
        return runCatching{
            val file=File(dir,"result")
            if(file.canonicalFile!=file || !file.isFile || file.length()>8192)return "WAIT"
            val lines=file.readLines().filter { it.matches(Regex("SW7 [A-Z0-9_ -]{1,96}")) }
            val issue=lines.lastOrNull{it.startsWith("SW7 WHY ") || it.startsWith("SW7 ERROR ")}
            if(File(dir,"done").isFile)(issue?.substringAfterLast(" ") ?: "DONE")
            else if("SW7 READY" in lines)"READY" else "WAIT"
        }.getOrDefault("WAIT")
    }
}
