package inc.`fun`.joyride.duet

/** A one-shot explicit start request, never restored after app restart/backgrounding. */
internal class DuetLaunchGate {
    private var request:String?=null
    private var deadline=0L
    fun arm(id:String,now:Long){request=id;deadline=now+15_000}
    fun clear(){request=null;deadline=0}
    fun consume(id:String?,connected:Boolean,now:Long):Boolean{
        if(now>=deadline){clear();return false}
        if(!connected||request==null||id!=request)return false
        clear()
        return true
    }
}
