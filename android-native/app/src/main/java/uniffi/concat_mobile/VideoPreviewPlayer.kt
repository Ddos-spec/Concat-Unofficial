package uniffi.concat_mobile

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import java.io.File
import kotlin.math.abs

/** Single video decoder, with all player calls on its application looper.
 * The editor remains the timeline clock and the external audio mixer. */
@OptIn(UnstableApi::class)
internal class VideoPreviewPlayer(context: Context) {
    private val app=context.applicationContext
    private val main=Handler(Looper.getMainLooper())
    private val lock=Any()
    private var pending: Request?=null
    private var posted=false
    private var closed=false
    private var player:ExoPlayer?=null
    private var path=""
    private var surface:Surface?=null
    private var outputSize:Size?=null
    private var effectKey:List<Any?>?=null
    @Volatile var error:String=""
        private set
    @Volatile var ready:Boolean=false
        private set
    @Volatile private var timelineSec=0.0
    private val clock:()->Double={timelineSec}
    private data class Request(val clip:ClipView?,val effects:List<String>,val milliseconds:Long,val speed:Float,
        val pitch:Float,val playing:Boolean,val forceSeek:Boolean,val canvasAspect:Float,val volume:Float?)

    fun update(clip:ClipView?,effects:List<String>,milliseconds:Long,speed:Float,pitch:Float,playing:Boolean,forceSeek:Boolean,
        canvasAspect:Float=0f,volume:Float?=null,timelineSec:Double=0.0){
        // Read by timed and animated effects while they draw.
        this.timelineSec=timelineSec
        synchronized(lock){
            if(closed)return
            pending=Request(clip?.copy(),effects.toList(),milliseconds,speed,pitch,playing,forceSeek || pending?.forceSeek==true,canvasAspect,volume)
            if(!posted){posted=true;main.post(drain)}
        }
    }
    private val drain=Runnable{
        val request=synchronized(lock){posted=false;val value=pending;pending=null;if(closed)null else value}
        if(request!=null)try{apply(request)}catch(e:Exception){failed()}
    }
    /** The replacement of a paused player that is waiting for edits to settle. */
    private var rebuild:Runnable?=null
    /** Rises when the editor has to hand over a new surface. */
    @Volatile var surfaceGeneration:Int=0
        private set
    private var failures=0
    private var lastFailure=0L
    /** A player that reported an error stays dead, and the next one cannot draw on the
     * same surface while the dead pipeline still holds it. So the player is dropped and a
     * fresh surface asked for; binding it starts a new player. Three failures within half
     * a minute of each other end the attempts. */
    private fun recover(){
        val now=SystemClock.elapsedRealtime()
        if(now-lastFailure>30_000L)failures=0
        lastFailure=now
        rebuild?.let(main::removeCallbacks);rebuild=null
        release()
        if(failures<3){failures++;surface=null;surfaceGeneration++}
    }
    private fun release(){
        val old=player ?: return
        // Forgotten first: a release that times out reports an error, which is no longer ours.
        player=null;path="";effectKey=null
        old.release()
    }
    private fun failed(){error="Media3 preview failed";ready=false;release()}
    private fun onMain(action:()->Unit){if(Looper.myLooper()==main.looper)action()else main.post{action()}}
    fun bind(value:Surface?,width:Int=0,height:Int=0){onMain{
        if(!synchronized(lock){closed}){
            surface=value?.takeIf{it.isValid}
            outputSize=if(width>0&&height>0)Size(width,height)else null
            player?.let{it.setVideoSurface(surface);sizeOutput(it)}
        }
    }}
    /** Video effects render into a plain Surface only once the renderer is told
     * its size; without this every frame fails with "width -1 must be positive". */
    private fun sizeOutput(p:ExoPlayer){
        val size=outputSize ?: return
        if(surface==null)return
        for(index in 0 until p.rendererCount){
            if(p.getRendererType(index)!=C.TRACK_TYPE_VIDEO)continue
            p.createMessage(p.getRenderer(index))
                .setType(Renderer.MSG_SET_VIDEO_OUTPUT_RESOLUTION).setPayload(size).send()
        }
    }
    // The old pipeline has to let go of the surface before the next player takes it, which a
    // slow GPU does not manage in the half second Media3 waits by default.
    private fun player():ExoPlayer=player ?: ExoPlayer.Builder(app).setReleaseTimeoutMs(3_000L).build().also{p->
        p.repeatMode=Player.REPEAT_MODE_OFF
        p.addListener(object:Player.Listener{
            override fun onRenderedFirstFrame(){if(player===p){ready=true;error=""}}
            override fun onPlayerError(error:PlaybackException){
                if(player!==p)return
                this@VideoPreviewPlayer.error="Media3 preview error ${error.errorCode}";ready=false
                main.post{if(player===p)recover()}
            }
        })
        p.setVideoSurface(surface);sizeOutput(p);player=p
    }
    private fun apply(request:Request){
        // Whatever was waiting to be rebuilt is for an older request.
        rebuild?.let(main::removeCallbacks);rebuild=null
        val clip=request.clip
        if(clip==null || !File(clip.sourcePath).isFile){
            player?.stop();player?.clearMediaItems();path="";ready=false;effectKey=null;return
        }
        // Values only: a FloatArray in here would differ from itself on every seek.
        val key=listOf(clip.brightness,clip.contrast,clip.saturation,clip.adjust,clip.filterName,clip.filterIntensity,
            clip.mask,clip.chroma,clip.opacity,request.effects,clip.exposure,clip.temperature,clip.tint,
            clip.highlights,clip.shadows,clip.sharpen,clip.vignette,clip.fade,
            clip.crop,clip.mirror,clip.rotationDeg,clip.background,request.canvasAspect,
            clip.motionOpacity.isEmpty(),clip.curves,clip.hsl,
            // The light shader holds the clip, so its timing is part of what it was built from.
            clip.light,clip.deflicker.hashCode(),if(hasLight(clip)) listOf(clip.start,clip.sourceOffset,clip.duration,clip.playbackRate) else null)
        // A player keeps the effects its pipeline started with when it is paused:
        // setting others changes nothing on screen. So a paused player is replaced,
        // once a slider has settled.
        if(player!=null && effectKey!=null && key!=effectKey && !request.playing){
            rebuild=Runnable{
                rebuild=null
                if(!synchronized(lock){closed}){
                    // Asked for by an edit, so it starts with a fresh count of attempts.
                    failures=0
                    release()
                    try{apply(request)}catch(e:Exception){failed()}
                }
            }.also{main.postDelayed(it,250L)}
            return
        }
        val p=player()
        val changed=path!=clip.sourcePath
        if(changed){
            ready=false;error="";path=clip.sourcePath;effectKey=null
            p.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))),request.milliseconds)
        }
        if(key!=effectKey){
            p.setVideoEffects(HardwareExporter.previewEffects(clip,request.effects,request.canvasAspect,clock));sizeOutput(p);effectKey=key
        }
        if(changed)p.prepare()
        p.volume=(request.volume ?: clip.volume.toFloat()).coerceIn(0f,1f)
        val play=request.playing && !clip.reversed && !clip.frozen
        if(abs(p.playbackParameters.speed-request.speed)>0.02f || abs(p.playbackParameters.pitch-request.pitch)>0.02f){
            p.playbackParameters=PlaybackParameters(request.speed,request.pitch)
        }
        if(!changed && (request.forceSeek || abs(p.currentPosition-request.milliseconds)>(if(play)450L else 25L)))p.seekTo(request.milliseconds)
        p.playWhenReady=play
    }
    fun close(){
        synchronized(lock){if(closed)return;closed=true;pending=null;main.removeCallbacks(drain)}
        onMain{rebuild?.let(main::removeCallbacks);rebuild=null;release();surface=null;ready=false}
    }
}
