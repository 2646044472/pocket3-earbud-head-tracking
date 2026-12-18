package dev.headbridge.pocket

import android.content.*
import android.database.Cursor
import android.net.Uri
import android.os.*
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** A small status channel for the paired user's USB helper. No storage or
 * sensors are exported. All state lives in the normal application process.
 * See AndroidManifest for the additional system permission on this provider. */
class SetupProvider:ContentProvider() {
    private val main=Handler(Looper.getMainLooper())
    override fun onCreate()=true
    override fun call(method:String,arg:String?,extras:Bundle?):Bundle {
        if(Binder.getCallingUid()!=2000 || arg!=null || extras?.isEmpty==false)
            throw SecurityException("Only local development status is available")
        if(method !in METHODS)return reply("unknown")
        val task=FutureTask { Session.get(requireNotNull(context)).setupCall(method) }
        if(Looper.myLooper()==Looper.getMainLooper())task.run() else main.post(task)
        return try{reply(task.get(2600,TimeUnit.MILLISECONDS))}
        catch(e:Exception){ task.cancel(false);reply("unavailable") }
    }
    private fun reply(value:String)=Bundle().apply{putString("x3",value)}
    override fun getType(uri:Uri):String?=null
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,
                       selectionArgs:Array<out String>?,sortOrder:String?):Cursor?=null
    override fun insert(uri:Uri,values:ContentValues?):Uri?=null
    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?)=0
    override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?)=0
    companion object {
        private val METHODS=setOf("check","start0","start10","start20","start60","reconnect","prime",
            "recover","prove","live","ping","signal","ending","restored","verify","untouched","status")
    }
}
