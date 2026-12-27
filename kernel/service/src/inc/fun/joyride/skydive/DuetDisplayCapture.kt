package inc.`fun`.joyride.skydive

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** Owner-approved display. Attach a surface only while a screenshot is requested. */
internal class DuetDisplayCapture(context:Context,data:Intent,private val screen:Rect,private val revoked:()->Unit):AutoCloseable{
    private val main=Handler(Looper.getMainLooper())
    private val scale=minOf(1.0,1200.0/maxOf(screen.width(),screen.height()))
    private val width=(screen.width()*scale).roundToInt().coerceAtLeast(1)
    private val height=(screen.height()*scale).roundToInt().coerceAtLeast(1)
    private val projection=context.getSystemService(MediaProjectionManager::class.java)!!
        .getMediaProjection(Activity.RESULT_OK,data)?:error("Projection denied")
    private val reader=ImageReader.newInstance(width,height,PixelFormat.RGBA_8888,2)
    private var display:VirtualDisplay?=null
    private var closed=false
    private var sizeVerified=false
    private val callback=object:MediaProjection.Callback(){
        override fun onStop(){if(!closed)revoked()}
        override fun onCapturedContentResize(w:Int,h:Int){
            if(closed)return
            sizeVerified=w==screen.width()&&h==screen.height()
            if(!sizeVerified)revoked()
        }
        override fun onCapturedContentVisibilityChanged(isVisible:Boolean){
            if(!closed&&!isVisible)revoked()
        }
    }
    init{
        try{
            projection.registerCallback(callback,main)
            display=projection.createVirtualDisplay("Joyride Duet display",width,height,
                context.resources.displayMetrics.densityDpi,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,null,null,main)
            check(display!=null)
        }catch(e:Exception){close();throw e}
    }
    private fun detach(){
        reader.setOnImageAvailableListener(null,null)
        display?.surface=null
        while(true)(reader.acquireNextImage()?:break).close()
    }
    suspend fun capture(bounds:Rect):Bitmap?{
        if(closed||!screen.contains(bounds)||bounds.isEmpty)return null
        val vd=display?:return null
        return try{
            withTimeoutOrNull(4500){
                suspendCancellableCoroutine<Bitmap?>{cont->
                    detach()
                    reader.setOnImageAvailableListener({source->
                        val image=source.acquireLatestImage()?:return@setOnImageAvailableListener
                        var result:Bitmap?=null
                        try{
                            if(!closed&&cont.isActive&&sizeVerified){
                                val plane=image.planes[0]
                                check(plane.pixelStride==4&&plane.rowStride>=width*4)
                                val packed=java.nio.ByteBuffer.allocateDirect(width*height*4)
                                for(y in 0 until height){
                                    val row=plane.buffer.duplicate()
                                    row.position(y*plane.rowStride)
                                    row.limit(y*plane.rowStride+width*4)
                                    packed.put(row)
                                }
                                packed.flip()
                                val padded=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
                                try{
                                    padded.copyPixelsFromBuffer(packed)
                                    // Do not expose status bars or pixels outside the verified foreground app.
                                    val l=(bounds.left*scale).roundToInt().coerceIn(0,width-1)
                                    val t=(bounds.top*scale).roundToInt().coerceIn(0,height-1)
                                    val r=(bounds.right*scale).roundToInt().coerceIn(l+1,width)
                                    val b=(bounds.bottom*scale).roundToInt().coerceIn(t+1,height)
                                    val crop=Bitmap.createBitmap(padded,l,t,r-l,b-t)
                                    result=if(crop===padded)padded.copy(Bitmap.Config.ARGB_8888,false)else crop
                                }finally{padded.recycle()}
                            }
                        }catch(_:Exception){result?.recycle();result=null}finally{image.close()}
                        if(cont.isActive)cont.resume(result)else result?.recycle()
                    },main)
                    vd.surface=reader.surface
                }
            }
        }catch(_:Exception){null}finally{if(!closed)runCatching{detach()}}
    }
    override fun close(){
        if(closed)return
        closed=true
        runCatching{detach()}
        runCatching{display?.release()}
        display=null
        runCatching{reader.close()}
        runCatching{projection.unregisterCallback(callback)}
        runCatching{projection.stop()}
    }
}
