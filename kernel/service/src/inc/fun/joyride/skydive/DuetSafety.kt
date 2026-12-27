package inc.`fun`.joyride.skydive
import java.net.URI
import kotlin.math.abs

internal object DuetSafety {
    fun endpoint(value:String):Boolean = runCatching {
        val u=URI(value)
        u.scheme=="https" && !u.host.isNullOrBlank() && u.userInfo==null &&
            u.query==null && u.fragment==null && (u.path.isEmpty()||u.path=="/") &&
            !u.host.equals("localhost",true)
    }.getOrDefault(false)
    fun token(value:String)=value.matches(Regex("[a-zA-Z0-9_-]{32,128}"))
    // A conservative first release: only the owner's selected app, with explicit
    // disallow rules for common sensitive/system packages. Not a universal bank detector.
    fun packageAllowed(pkg:String,own:String):Boolean {
        val p=pkg.lowercase()
        return p.matches(Regex("[a-z0-9_.]+")) && p!=own.lowercase() && !p.startsWith("inc.fun.joyride") &&
            p !in setOf("com.android.settings","com.android.systemui","com.anthropic.aibo","com.anthropic.claude","com.openai.chatgpt") &&
            listOf("permissioncontroller","packageinstaller","payment","bank","wallet","broker","securit","passkey","password","authenticator","knox").none {it in p}
    }
    fun aspectMatches(w:Int,h:Int,bw:Int,bh:Int)=w>0&&h>0&&bw>0&&bh>0&&abs(w.toDouble()/h/(bw.toDouble()/bh)-1)<0.04
    fun point(x:Int,y:Int,w:Int,h:Int,left:Int,top:Int,bw:Int,bh:Int):Pair<Int,Int>?{
        if(w<=0||h<=0||bw<=0||bh<=0||x !in 0 until w||y !in 0 until h)return null
        return left+(x.toLong()*bw/w).toInt() to top+(y.toLong()*bh/h).toInt()
    }
}
