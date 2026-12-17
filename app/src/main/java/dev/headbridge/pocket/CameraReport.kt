package dev.headbridge.pocket

import java.util.Locale

/** Numeric health counters only. The report must outlive the socket, never retain it. */
internal class CameraStats {
    private var frames=0L
    private var first=0L
    private var last=0L
    private var duplicates=0L
    private var rejected=0L
    private var warnings=0L
    private var commands=0L
    private var layout=0
    private var problem:String?=null

    @Synchronized fun repeatPacket(){duplicates++}
    @Synchronized fun sample(value:CameraPose?,now:Long,bytes:Int=0,issue:String?=null){
        if(bytes>0)layout=bytes
        if(issue!=null)problem=issue
        if(value==null){rejected++;return}
        if(value.jam)warnings++
        if(frames++==0L)first=now
        last=now
    }
    @Synchronized fun velocity(){commands++}
    @Synchronized fun snapshot(now:Long, finished:Boolean):String=buildString{
        append("云台反馈 $frames 帧")
        if(frames>=3 && last>first)append(String.format(Locale.ROOT,"，平均 %.1f Hz",(frames-1)*1e9/(last-first)))
        if(!finished && frames>0){
            val age=((now-last).coerceAtLeast(0)/MS)
            append(if(age<=350)"，最近 ${age} 毫秒" else "，已中断")
        }
        appendLine()
        appendLine("重复反馈包 $duplicates 个，异常帧 $rejected 个，状态警告 $warnings 次")
        if(layout>0)appendLine("最近云台反馈长度 $layout 字节")
        problem?.let{appendLine("上次提醒 · $it")}
        append("非中性摇杆指令 $commands 条")
    }
}

/** The UI exports only pre-defined step names, elapsed time and counters. */
internal class CameraReport(private val start:Long=System.nanoTime()) {
    private var stats=CameraStats()
    private val stages=ArrayList<String>()
    private var last=""
    private var finished=false
    fun observe(counters:CameraStats){ if(!finished)stats=counters }
    fun stage(text:String,now:Long=System.nanoTime()){
        if(finished || stages.size>=18)return
        val label=when(text){
            "正在连接 Pocket 3 蓝牙" -> "开始连接蓝牙"
            "等待相机配对" -> "蓝牙就绪，等待配对"
            "请在 Pocket 3 屏幕确认配对" -> "等待相机端确认"
            "配对完成，正在取得相机网络" -> "配对通过"
            "正在唤醒相机 Wi-Fi" -> "已取得相机网络信息"
            "请在系统提示中加入相机 Wi-Fi" -> "等待系统加入 Wi-Fi"
            "已连相机 Wi-Fi，正在握手" -> "Wi-Fi 已连接"
            "链路已连，等待云台角度" -> "云台通信握手完成"
            "未加入相机网络，请确认 Wi-Fi 提示" -> "未加入 Wi-Fi"
            "相机 Wi-Fi 已断开" -> "Wi-Fi 断开"
            "相机未接受连接，请检查相机屏幕" -> "配对未通过"
            "相机未提供网络信息，请断开其他控制应用后重试" -> "未取得网络信息"
            "云台链路未建立，请检查相机连接" -> "云台通信握手失败"
            "未收到有效云台角度，已断开" -> "未收到有效云台角度"
            "配对超时，请检查相机上的确认提示" -> "配对超时"
            "连接失败，请检查蓝牙和 Wi-Fi 权限" -> "连接或授权失败"
            "已断开相机" -> "本机结束连接"
            "已开始跟随" -> "手动开始跟随"
            "已停止跟随" -> "已停止跟随"
            else -> return
        }
        if(label==last)return
        if(stages.size>=28)stages.removeAt(0)
        stages+=String.format(Locale.ROOT,"%4.1f 秒   %s",(now-start).coerceAtLeast(0)/1e9,label)
        last=label
    }
    fun finish(reason:String,now:Long=System.nanoTime()){
        stage(reason,now)
        finished=true
    }
    fun summary(now:Long=System.nanoTime()):String=buildString{
        appendLine(if(finished)"Pocket 3 · 已结束" else "Pocket 3 · 本次连接")
        appendLine(stats.snapshot(now,finished))
        for(line in stages)append("\n").append(line)
    }
}
