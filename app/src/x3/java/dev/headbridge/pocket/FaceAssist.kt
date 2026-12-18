@file:Suppress("DEPRECATION")
package dev.headbridge.pocket

import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.Camera
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions

/** No recorder, microphone, or photo files. Keep at most one inference in flight. */
internal class FaceAssist(private val displayDegrees:Int,private val accept:(EasyAngles.Face?)->Unit,
                          private val failed:()->Unit):AutoCloseable {
    private val main=Handler(Looper.getMainLooper())
    private val thread=HandlerThread("AngleReference").apply { start() }
    private val worker=Handler(thread.looper)
    private var camera:Camera?=null
    private var sink:SurfaceTexture?=null
    private var detector:FaceDetector?=null
    @Volatile private var closed=false
    @Volatile private var running=false
    private fun fail(){ main.post { if(!closed){close();failed()} } }
    fun start(){
        worker.post {
            if(closed)return@post
            try{
                val info=Camera.CameraInfo()
                val id=(0 until Camera.getNumberOfCameras()).first {
                    Camera.getCameraInfo(it,info)
                    info.facing==Camera.CameraInfo.CAMERA_FACING_FRONT
                }
                val rotate=(info.orientation+displayDegrees)%360
                val model=FaceDetection.getClient(FaceDetectorOptions.Builder()
                    .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                    .setMinFaceSize(.18f).build())
                detector=model
                val c=Camera.open(id)
                camera=c
                val p=c.parameters
                val size=p.supportedPreviewSizes.minBy { kotlin.math.abs(it.width-960)+kotlin.math.abs(it.height-720) }
                p.setPreviewSize(size.width,size.height)
                p.previewFormat=ImageFormat.NV21
                c.parameters=p
                val texture=SurfaceTexture(false)
                sink=texture
                c.setPreviewTexture(texture)
                c.setErrorCallback { _,_->fail() }
                var next=0L
                c.setPreviewCallback { bytes,_->
                    val at=System.nanoTime()
                    if(closed || running || at<next || bytes==null)return@setPreviewCallback
                    running=true
                    next=at+65*MS
                    try{
                        val input=InputImage.fromByteArray(bytes,size.width,size.height,rotate,InputImage.IMAGE_FORMAT_NV21)
                        model.process(input).addOnCompleteListener { task->
                            running=false
                            if(!closed){
                                if(!task.isSuccessful)fail()
                                else {
                                    val one=task.result.singleOrNull()
                                    accept(one?.takeIf{minOf(it.boundingBox.width(),it.boundingBox.height())>=120}
                                        ?.let { EasyAngles.Face(it.headEulerAngleY.toDouble(),it.headEulerAngleX.toDouble(),at,it.headEulerAngleZ.toDouble()) })
                                }
                            }
                        }
                    }catch(e:Exception){fail()}
                }
                if(!closed)c.startPreview()
            }catch(e:Exception){fail()}catch(e:LinkageError){fail()}
        }
    }
    override fun close(){
        if(closed)return
        closed=true
        worker.post {
            runCatching{camera?.setPreviewCallback(null)}
            runCatching{camera?.stopPreview()}
            runCatching{camera?.release()}
            runCatching{sink?.release()}
            runCatching{detector?.close()}
            thread.quitSafely()
        }
    }
}
