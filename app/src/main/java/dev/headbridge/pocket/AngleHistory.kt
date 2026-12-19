package dev.headbridge.pocket

import java.util.Locale

/** Recent synchronized samples only. No file, automatic log or broadcast. */
internal class AngleHistory {
    private data class Row(val t:Long,val values:List<Angles>,val mode:String,val q:Rotation?)
    private val rows=ArrayDeque<Row>()
    var stop=""
    fun clear(){rows.clear();stop=""}
    fun add(p:CameraPose,head:Angles,body:Double,lean:Double,look:Angles,goal:Angles?,mode:String,q:Rotation?){
        if(p.time<=(rows.lastOrNull()?.t?:-1L))return
        val target=goal?:Angles(Double.NaN,Double.NaN)
        rows.add(Row(p.time,listOf(head,Angles(body,lean),Angles(wrap(p.yaw),-p.pitch),
            Angles(wrap(body+p.yaw),lean-p.pitch),look,target),mode,q))
        while(rows.size>1400 || p.time-rows.first().t>120000*MS)rows.removeFirst()
    }
    fun report()=buildString{
        appendLine("Vela ms mode headXY bodyXY jointXY lensXY lookXY targetXY w x y z")
        val start=rows.firstOrNull()?.t?:return@buildString
        for(r in rows){
            append("Vela ").append((r.t-start)/MS).append(' ').append(r.mode)
            for(v in r.values)append(String.format(Locale.ROOT," %.1f %.1f",v.right,v.up))
            r.q?.let{q->append(String.format(Locale.ROOT," %.6f %.6f %.6f %.6f",q.w,q.x,q.y,q.z))}
            appendLine()
        }
        if(stop.isNotEmpty())appendLine("Vela stop "+stop)
    }
}
