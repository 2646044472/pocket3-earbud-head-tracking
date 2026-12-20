package dev.headbridge.pocket

/**
 * A complete copy set for the app and its head-tracker process. The control
 * loop and tests are plain Kotlin and run without Android resources. Language
 * changes are applied only between sessions, never during an active capture.
 */
internal class AppText(val english: Boolean) {
    private fun text(zh: String, en: String) = if (english) en else zh

    // Home
    val appName = text("Vela", "Vela")
    val helpLabel = text("使用帮助", "Help")
    val settingsTitle = text("跟随设置", "Tracking settings")
    val preview = text("跟随预览", "Preview")
    val pan = text("水平", "Pan")
    val tilt = text("俯仰", "Tilt")
    val target = text("镜头目标", "Target")
    val camera = text("相机反馈", "Camera")
    val recenter = text("回正", "Recenter")
    val connectX3 = text("连接 Enco X3", "Connect Enco X3")
    val stopTracking = text("停止跟随", "Stop tracking")
    val cancelStart = text("取消启动", "Cancel start")
    val restoring = text("正在恢复", "Restoring…")
    val cancelSetup = text("取消准备", "Cancel setup")
    val checkRestore = text("核对与恢复", "Check & restore")
    val cancelConnect = text("取消连接", "Cancel connection")
    val checkPlayback = text("检查播放", "Check playback")
    val connectionHelp = text("连接帮助", "Connection help")
    val calibrate = text("校准方向", "Calibrate")
    val connectPocket = text("连接 Pocket 3", "Connect Pocket 3")
    val cameraStatus = text("查看相机连接", "Camera status")
    val checkSettings = text("核对设置", "Check settings")
    val startTracking = text("开始跟随", "Start tracking")
    val tracking = text("跟随中", "Tracking")
    val starting = text("启动中", "Starting")
    val settingUp = text("准备中", "Setting up")
    val waitingAngles = text("等待角度", "Waiting for data")
    val offline = text("未连接", "Disconnected")
    val liveAngles = text("实时角度", "Live angles")
    val backgroundOn = text("口袋模式", "Pocket mode")
    val foregroundOnly = text("仅前台", "Foreground only")
    fun timer(time: String) =
        if (english) "$time left   ·   End & restore   ›" else "剩余 $time   ·   结束并恢复   ›"

    // Permissions and earbud setup
    val keepOpen = text("请让 Vela 保持在前台", "Keep Vela open.")
    val permissionTitle = text("需要设备权限", "Device access required")
    val permissionDetail = text(
        "允许「附近设备」后，Vela 才能识别耳机、连接相机。使用后台跟随时，还需要通知权限，方便随时停止。",
        "Allow Nearby devices to detect your earbuds and connect to Pocket 3. To stop background tracking from a notification, also allow notifications."
    )
    val permissionButton = text("应用权限设置", "Open app settings")
    val stopFirst = text("请先停止跟随", "Stop tracking first.")
    val lastSessionTitle = text("请核对上次的设置", "Check the last session")
    val lastSessionDetail = text(
        "上次结束时未能确认临时权限已收回。请用 USB 连接电脑，在 Vela 准备工具中查看状态。",
        "The last session could not confirm cleanup. Connect via USB and check Status in Vela Setup."
    )
    val ok = text("知道了", "Got it")
    val earbudsTitle = text("连接准备", "Set up your earbuds")
    val earbudsFit = text(
        "戴好双耳，把媒体输出切到 X3。可用 AAC 或 LHDC，欢律可以留在后台。",
        "Wear both earbuds and select X3 for media. AAC and LHDC work. HeyMelody can stay open."
    )
    val firstSetup = text(
        "点「手机准备」，授权 Shizuku。手机重启后需重新启动服务，也可以用电脑 USB 准备。",
        "Use Phone setup with Shizuku. Restart the service after a reboot or use USB setup."
    )
    val temporaryEffects = text(
        "仅在需要时短暂切换通话。临时开放头姿期间，其他应用也可能读取。用完请点「结束并恢复」。",
        "Setup may briefly interrupt call audio and make motion available to other apps. Tap End & restore after use."
    )
    val stopForSetup = text("停止读取，重新准备", "Stop reading and set up again")
    val retryMotion = text("重试读取", "Retry motion input")
    val readMotion = text("直接读取头姿", "Read live motion")
    val bluetoothSettings = text("打开蓝牙设置", "Bluetooth settings")
    val endRestore = text("结束并恢复", "End & restore")
    val head = text("头部", "Head")
    val estimate = text("预估", "Est.")
    val faceForAngles = text("点回正，选择当前方向为中心", "Face forward and tap Recenter.")
    fun headAngles(prefix: String, panAngle: String, tiltAngle: String) =
        if (english) "$prefix  ·  Pan $panAngle    Tilt $tiltAngle" else "$prefix  ·  水平 $panAngle    俯仰 $tiltAngle"
    val silentOn = text(
        "静音音轨已开启。播放音乐时可以关闭。",
        "The silent track is on. You can turn it off when playing music."
    )
    val silentHint = text("持续播放音乐，或开启静音音轨。", "Keep audio playing or try the silent track.")
    val silentStop = text("关闭静音音轨", "Stop silent track")
    val silentStart = text("开启静音音轨", "Play silent track")
    val recalibrate = text("重新校准", "Recalibrate")
    val lastCalibration = text("上次校准结果", "Last calibration")
    val disconnectInput = text("断开头姿读取", "Disconnect motion input")

    // Help and controls
    val endTitle = text("结束并恢复设置？", "End this session?")
    val endDetails = text(
        "停止跟随、断开相机并收回本次临时开放的头姿权限。耳机音质和音效保持不变。",
        "Stop tracking, disconnect the camera and close any temporary motion access. Sound settings stay unchanged."
    )
    val helpTitle = text("使用 Vela", "Using Vela")
    val helpEarbuds = text("1   连接 Enco X3", "1   Connect Enco X3")
    val helpEarbudsBody = text(
        "戴好双耳，X3 只连手机，关闭手机全局空间音频。AAC 和 LHDC 都可以，Hi-Res 和耳机空间音效按喜好设置，欢律可留在后台。点「准备」，轻轻转头即可。",
        "Wear both earbuds and connect X3 only to this phone. Turn off phone spatial audio. Keep AAC or LHDC, Hi-Res and earbud effects as you like. HeyMelody can stay open. Tap setup and turn gently."
    )
    val helpCalibrate = text("2   校准方向", "2   Calibrate")
    val helpCalibrateBody = text(
        "点「Enco X3 → 前摄精校」。固定手机，正视、右转、抬头、左转、低头。成功后会记住方向，以后只需按需回正。",
        "Tap Enco X3 for precision calibration. Look ahead, right, up, left and down. Recenter as needed."
    )
    val helpCamera = text("3   连接 Pocket 3", "3   Connect Pocket 3")
    val helpCameraBody = text(
        "选择跟随模式，关闭智能跟随，松开摇杆。退出其他相机控制软件，在 Vela 中选自己的相机，确认配对并加入 Wi-Fi。",
        "Power on the camera and select Follow mode. Close other camera apps. Select your camera in Vela, confirm pairing and join its Wi-Fi network."
    )
    val helpStart = text("4   开始跟随", "4   Start tracking")
    val helpStartBody = text(
        "绿点是目标，金环是相机反馈。口袋模式支持锁屏。胸挂时相机短暂断流会暂停并重连，X3 连续在线且原零点通过核对才会续跟。耳机重置后请回正，手动停止后不会自动重启。",
        "Green is the target, gold is camera feedback. Pocket mode works on lock. Chest mode pauses on signal loss and resumes only after a short camera gap with continuous X3 motion and a verified center. Recenter after an X3 reset. Manual stops stay stopped."
    )
    val helpEnd = text(
        "外出使用完，请先点「结束并恢复」再收起耳机。\nVela   ·   胸挂时用相机补偿转身",
        "When finished, tap Enco X3 and choose End & restore before putting the earbuds away.\nVela   ·   Camera-based turn compensation"
    )
    val viewSummary = text("查看本次记录", "View session report")
    val summaryTitle = text("本次记录", "Session report")
    val summaryExplanation = text(
        "帧龄是耳机采样到手机处理的时间。实际拍摄延迟需用相机另测。退出应用后不保留记录。",
        "Sample age is the time between measurement and the control step. Measuring end-to-end latency requires a real camera. Statistics last only for this app session."
    )
    val done = text("完成", "Done")
    val settingsBusy = text("请先停止跟随再调整", "Stop tracking before changing settings.")
    val smoothHint = text("起停更柔和，适合慢速取景。", "Eases into motion for subtle framing.")
    val naturalHint = text("滤掉轻微抖动，转头时及时跟上。", "Smooths out small shakes during turns.")
    val mountWaiting = text("等待机身方向，若持续无信号可改用灵敏档","Waiting for handle heading. Use Quick if unsupported.")
    val mountLost = text("机身方向中断，请面朝前方点回正","Handle heading lost. Face forward and recenter.")
    val chest = text("胸挂","Chest")
    val chestHint = text("从 X3 转角扣除 Pocket 3 的转身角度。侧看保留，手机可换位置。","Subtracts handle rotation from earbud pan. Phone orientation is ignored.")
    val quickHint = text("旅行扫景时加快转动，接近目标时减速。1.00× 等角度，1.20× 放大转幅。", "Accelerates for fast pans and brakes near the target. 1.00× matches head angle.")
    val response = text("响应", "Response")
    val gain = text("跟随倍率", "Tracking gain")
    val angleLimits = text("水平 / 俯仰上限\n胸挂 ±43° / ±40°　灵敏 ±60° / ±34°\n自然、柔和 ±30° / ±17°", "Pan / tilt limits\nChest ±43° / ±40° · Quick ±60° / ±34°\nOthers ±30° / ±17°")
    val invertPan = text("水平反向", "Reverse pan")
    val invertTilt = text("俯仰反向", "Reverse tilt")
    val backgroundOption = text("口袋模式 · 锁屏继续跟随", "Pocket mode · continue on lock")
    val backgroundHint = text(
        "锁屏仍会转动云台。请开启通知，随时点停止。仅在跟随时保持设备唤醒。",
        "Tracking stays active on lock. Use the notification to stop."
    )
    val save = text("保存设置", "Save settings")

    // Calibration and camera setup
    val waitForStream = text("请先保持耳机角度连续", "Wait for a steady stream of motion data.")
    val cueInstructions = text(
        "约 15 秒。跟着箭头轻转约 15°，停稳等下一步。每次回正看同一个点。",
        "Allow about 15 seconds. Move about 15° and hold until the next prompt. Look at the same point each time you face forward."
    )
    val cueCaution = text(
        "方向和角度差已保存。下次自动沿用，需要时再点回正。",
        "Saved the axes and angle differences. Recenter as needed."
    )
    val beginCalibration = text("开始校准", "Start calibration")
    val stableFirst = text("请先稳定输入", "Wait for stable motion data.")
    val cueTitle = text("方向校准", "Calibration")
    val holdCue = text("保持不动，等下一步", "Hold this position")
    val centerCue = text("看正前方的固定点", "Look at a point straight ahead")
    val moveCue = text("轻转约 15°，然后停住", "Move about 15°, then hold")
    val calibrationLost = text(
        "头姿中断。已保存的精校仍在，角度恢复后请面朝前方点回正。",
        "Motion interrupted. Your saved calibration is kept. Face forward and recenter when motion returns."
    )
    val calibrationNext = text("先在预览里试试转头、点头。相机需要手动启动。", "Face forward and check the preview before starting.")
    val backToPreview = text("回到预览", "Back to preview")
    val connectAfter = text("当前操作结束后再连接相机", "Finish the current step before connecting the camera.")
    val disconnectCamera = text("断开相机", "Disconnect camera")
    val waitingFeedback = text("等待反馈", "Waiting for feedback")
    val scanning = text("正在搜索附近的 Pocket 3…", "Looking for a nearby Pocket 3…")
    val cameraInstructions = text(
        "相机选择跟随模式，关闭智能跟随，松开摇杆。配对时请看相机屏幕。",
        "Power on the camera and select Follow mode. Watch its screen for a pairing request."
    )
    val scanAgain = text("重新搜索", "Search again")
    val viewConnection = text("查看上次连接记录", "View last connection")
    val connectionHistory = text("上次相机连接", "Last camera connection")
    val selectCamera = text("选择相机", "Choose your camera")
    val idSuffix = text("尾号 ", "ID ending in ")
    val confirmCameraTitle = text("连接这台相机？", "Connect to this camera?")
    val confirmCameraBody = text(
        "在相机屏幕上确认配对，再允许加入相机 Wi-Fi。连接后可先看反馈，手动开始才会控制镜头。",
        "Confirm pairing on the camera, then join its Wi-Fi network. You can check camera feedback before starting tracking manually."
    )
    val connect = text("连接", "Connect")
    val waitForCamera = text(
        "等待最新头姿和相机反馈",
        "Face forward and wait for stable motion and camera feedback."
    )
    val confirmStartBody = text(
        "沿用上次回正的方向。镜头将按预览角度从当前位置转动，请给云台留出空间。",
        "The current preview offset will apply immediately from the camera position. Allow room for movement."
    )
    val backgroundStart = text(
        "口袋模式已开启，锁屏后会继续转动。可从通知栏停止。",
        "Tracking continues on lock. Stop from the notification."
    )
    val foregroundStart = text("仅在前台跟随，切换应用或锁屏即停。", "Tracking stops when you switch apps or lock the screen.")
    val invertedNotice = text("已启用方向反转，请先小幅试转。", "An axis is reversed. Test with a small movement first.")
    val confirmStart = text("确认开始", "Confirm start")

    // Live status and session guidance
    val inputIdle = text("连接后读取实时头姿", "Connect to read head motion")
    val cameraIdle = text("蓝牙配对与 Wi-Fi 连接", "Pair via Bluetooth and Wi-Fi")
    val checkingEarbuds = text("正在接入运动通道", "Connecting motion input")
    val reconnecting = text("耳机重连中", "Reconnecting X3")
    val validatingMotion = text("已收到角度，正在复核", "Verifying motion data")
    val subscribing = text("正在接入头姿", "Starting motion input")
    val ending = text("正在结束", "Ending session")
    val calibrated = text("已校准", "Calibrated")
    val receiving = text("角度接收中", "Receiving motion")
    val waitingFresh = text("已连接，等待新角度", "Waiting for fresh data")
    val motionOff = text("未开始读取", "Motion input off")
    val cameraLive = text("已连接  ·  反馈正常", "Connected  ·  Live feedback")
    val lockStops = text("口袋模式 · 锁屏继续，通知栏可停止", "Tracking stays on when locked. Use the notification to stop.")
    val leavingStops = text("离开此页会停止跟随", "Stay on this screen to keep tracking.")
    val enablingBackground = text("正在启动后台跟随", "Starting background tracking…")
    val checkingFresh = text("正在核对头姿和云台反馈", "Face forward while we check for new samples.")
    val centerGuide = text("当前方向停稳后自动定为中心", "Face forward and hold still to recenter.")
    val verifyPrevious = text("请用电脑核对上次的恢复结果", "Check the last session in Vela Setup.")
    val wearFirst = text("戴好双耳，把音频切到 Enco X3", "Wear both earbuds and play audio through the X3.")
    val keepPlaying = text("请保持播放，或开启静音音轨", "Keep audio playing or use the silent track.")
    val firstInput = text("等待第一组耳机角度", "Waiting for the first earbud samples…")
    val turnGently = text("轻轻转头，再看向正前方", "Turn your head slightly, then face forward.")
    val autoCenter = text("停稳后自动定中心，也可点「回正」", "Face forward and hold still to center automatically.")
    val previewFirst = text("可以先试转头，再校准水平和俯仰", "Calibrate to match your turns and nods.")
    val readyToPair = text("已校准，打开 Pocket 3 即可连接", "Calibrated. Try turning and nodding in preview.")
    val faceForward = text("等待新的头姿数据", "Waiting for fresh motion.")
    val readyToStart = text("准备就绪，给云台留空即可开始", "Ready. Make sure the gimbal has room to move.")

    // Connection and stop messages
    val screenOff = text("已锁屏，跟随已停", "Screen locked. Tracking stopped.")
    val leftScreen = text("已离开控制页", "Left the tracking screen.")
    val holdStill = text("请停稳", "Hold still")
    val resetMotion = text("头姿已重置，轻轻转头后点回正", "Motion reset. Turn gently, then recenter.")
    val waitingValid = text("等待有效角度", "Waiting for valid motion data")
    val noData = text("未读到角度，请检查播放", "No motion data. Check playback.")
    val setupEnded = text("准备会话已结束", "Setup session ended.")
    val motionInterrupted = text("角度中断，请检查播放", "Motion data stopped. Check playback.")
    val recenterTimeout = text("回正超时，请停稳后重试", "Recenter timed out. Hold still and try again.")
    val conditionsChanged = text("启动条件变化，请保持静止重试", "Conditions changed. Hold still and try again.")
    val foregroundMissing = text("后台服务未就绪", "Background service unavailable.")
    val retryAfterData = text("未收到新角度，请停稳重试", "No new samples. Hold still and try again.")
    val feedbackExpired = text("反馈已过期，跟随停止", "Camera feedback expired. Tracking stopped.")
    val checkingInput = text("检查蓝牙和角度通道", "Checking Bluetooth and motion input")
    val missingInput = text(
        "未接入耳机，请检查蓝牙和附近设备权限",
        "No earbud connection. Check Bluetooth and Nearby devices access."
    )
    val switchToX3 = text("请把音频切回 X3", "Switch audio back to the X3.")
    val outputChanged = text("音频输出已变化", "Audio output changed.")
    val subscribeFailure = text("无法订阅 X3 头姿", "Could not start X3 motion input.")
    val connectInputFirst = text("请先接入 X3 头姿通道", "Connect X3 motion input first.")
    val silentEnded = text("静音音轨中断，跟随停止", "Silent playback ended. Tracking stopped.")
    val silentUnavailable = text("静音音轨不可用，请用音乐播放", "Silent playback unavailable. Play music instead.")
    val inputDisconnected = text("已断开耳机输入", "Motion input disconnected.")
    val calibrationFailed = text("校准未完成，可重新试一次", "Calibration incomplete. Please try again.")
    val pocketLost = text("已断开 Pocket 3", "Pocket 3 disconnected.")
    val cameraLost = text("已断开相机", "Camera disconnected.")
    val recheckBeforeStart = text(
        "请检查校准和相机反馈，面向前方停稳",
        "Check calibration and feedback, then face forward and hold still."
    )
    val notificationsRequired = text("请开启通知，或改用前台跟随", "Allow notifications or use foreground mode.")
    val backgroundFailed = text("未能启动后台，请改用前台跟随", "Background tracking could not start. Use foreground mode.")
    val trackingStarted = text("已开始跟随", "Tracking started.")
    val stoppedAtPosition = text(
        "已停止跟随，镜头不会自动回正",
        "Tracking stopped. The camera will not recenter automatically."
    )
    val trackingStopped = text("已停止跟随", "Tracking stopped.")

    // Reports and notifications
    val lastTracking = text("最近一次跟随", "Last tracking session")
    val currentInput = text("本次耳机读取", "Current motion input")
    val lastInput = text("上次耳机读取", "Last motion input")
    val receivingPrefix = text("正在接收  ·  ", "Receiving  ·  ")
    val pausedPrefix = text("已暂停  ·  ", "Paused  ·  ")
    val controlEnded = text("控制会话已结束", "Tracking session ended.")
    val restoringSettings = text("正在核对并恢复耳机设置", "Checking and restoring earbud settings…")
    val stopNotificationMissing = text("控制通知不可用，跟随已停", "Stop notification unavailable. Tracking stopped.")
    val notificationStop = text("已从通知停止", "Stopped from notification.")
    val notificationChannel = text("云台跟随", "Gimbal tracking")
    val notificationTitle = text("Vela · 正在控制 Pocket 3", "Vela · Controlling Pocket 3")
    val notificationBody = text("Enco X3 · 锁屏继续跟随，使用下方停止", "Enco X3 · Tracking on lock. Use Stop.")
    val foregroundUnavailable = text("后台运行不可用，请使用前台模式", "Background service unavailable. Use foreground mode.")
    val appClosed = text("已关闭应用", "App closed.")
    val serviceEnded = text("后台服务已停止", "Background service stopped.")

    // Calibration
    val faceCue = text("正视前方", "Face forward")
    val rightCue = text("向右转头", "Turn right")
    val leftCue = text("向左转头", "Turn left")
    val returnCue = text("回到正前方", "Face forward again")
    val upCue = text("轻轻抬头", "Look up")
    val downCue = text("轻轻低头", "Look down")
    val facing = text("正视", "Facing forward")
    val turningRight = text("右转", "Turning right")
    val turningLeft = text("左转", "Turning left")
    val lookingUp = text("抬头", "Looking up")
    val lookingDown = text("低头", "Looking down")
    val cueStats = text("%d 帧  ·  %.1f Hz  ·  最长间隔 %d ms", "%d samples  ·  %.1f Hz  ·  Max gap %d ms")
    val retryCalibration = text("需要重新校准", "Calibrate again")
    val promptInterrupted = text(
        "读数或提示有中断。请保持播放，留在校准页。",
        "Motion data or prompts were interrupted. Keep audio playing and stay on the calibration screen."
    )
    fun poseUnsteady(step: String) =
        if (english) "Pause after each movement. Repeat the “$step” step." else "「$step」时还在移动。做完动作后停一下。"
    val centerDrift = text(
        "正视方向前后相差较大，回正时请始终看同一点。",
        "The center shifted. Look at the same point each time you face forward."
    )
    fun tooSmall(step: String) =
        if (english) "Move a little farther for “$step”. Aim for about 15° and hold." else "「$step」幅度偏小。请轻转约 15°，然后停住。"
    fun tooLarge(step: String) =
        if (english) "Use a smaller movement for “$step”. About 15° is enough." else "「$step」幅度过大。约 15° 就够了。"
    val notEnough = text("转动角度不足。", "Too little movement to calibrate.")
    val turnsMisaligned = text(
        "左右动作方向不一致，转头时请保持视线水平。",
        "The turns did not align. Keep your eyes level when turning left and right."
    )
    val nodsMisaligned = text(
        "抬头和低头方向不一致，点头时尽量不要转向。",
        "The nods did not align. Look up and down without turning sideways."
    )
    val singleAxis = text(
        "未分出两条独立的轴。请把转头和点头分开做。",
        "Could not identify two independent axes. Turn and nod in separate steps."
    )
    val mixedAxes = text("两个方向混在一起。请分开做水平和俯仰动作。", "The axes overlap. Keep turns and nods separate.")
    val axisReport = text(
        "右转 %+.1f°    左转 %+.1f°\n抬头 %+.1f°    低头 %+.1f°\n回正偏差 %.1f°\n%s",
        "Right %+.1f°    Left %+.1f°\nUp %+.1f°    Down %+.1f°\nCenter drift %.1f°\n%s"
    )
    val calibratedTitle = text("双轴校准完成", "Both axes calibrated")

    // Motion input and timed setup
    val streaming = text("正在接收", "Receiving")
    val paused = text("已暂停", "Paused")
    val sampleStats = text("  ·  %d 帧  ·  %.1f Hz", "  ·  %d samples  ·  %.1f Hz")
    fun rejectedStats(skipped: Int, losses: Int) =
        if (english) "\nSkipped $skipped  ·  Resets $losses" else "\n已忽略 $skipped 帧，信号重置 $losses 次"
    val ageStats = text(
        "\n收帧延时均值 %.1f ms，峰值 %.1f ms\n最长帧间隔 %.1f ms，最大转角 %.1f°",
        "\nSample age %.1f ms avg, %.1f ms peak\nMax gap %.1f ms  ·  Max angle %.1f°"
    )
    val axesReady = text("本次连接已校准双轴", "Both axes calibrated for this connection")
    val motionVerified = text("已确认角度变化，待校准双轴", "Motion detected. Calibrate both axes.")
    val motionRequested = text("请左右转头，确认角度变化", "Turn left and right to check for motion.")
    val noValidData = text("尚未收到有效的 X3 角度", "No valid X3 motion data yet.")
    val checkingX3 = text("正在核对 X3 的音频和头姿通道", "Checking X3 audio and motion input…")
    val keepWearing = text("耳机正在重连，请保持双耳佩戴", "Keep both earbuds in while they reconnect.")
    val provePrompt = text("正在确认角度持续更新", "Verifying fresh motion…")
    val checkPrompt = text("正在检查角度，请轻轻转头", "Turn gently to check motion input.")
    val restoringEarbuds = text("正在结束头姿读取", "Closing motion input…")
    val unchanged = text("准备已取消，设置未更改", "Setup canceled. No settings changed.")
    val restoreVerified = text("已核对恢复结果", "Restoration confirmed.")
    val restorePending = text("恢复待确认，请接电脑核对", "Restoration unconfirmed. Check with your computer.")
    val setupExpired = text("准备时限已到，正在结束", "Session time is up. Ending setup…")
    val helperLost = text("准备程序中断，等待恢复结果", "Setup interrupted. Waiting for restoration…")
    val motionUnavailable = text("耳机输入暂时不可用，请重试", "Motion input unavailable. Try again.")
    val motionTimedOut = text("耳机读取未响应，请重试", "Motion input timed out. Try again.")
    val inputNotStarted = text("耳机读取未启动", "Motion input did not start.")
    val inputClosed = text("耳机读取已退出，请重试", "Motion input closed. Try again.")
    val inputLost = text("耳机读取中断，请重新连接", "Motion input interrupted. Reconnect the earbuds.")
    val motionServiceUnavailable = text("无法连接耳机读取服务", "Could not connect to the motion service.")
    val checkEarbuds = text("请检查耳机连接", "Check the earbud connection.")
    val inputStartFailed = text("无法启动耳机读取，请重试", "Could not start motion input. Try again.")
    val reconnected = text("耳机已重连，轻轻转头后点回正", "Earbuds reconnected. Turn gently, then recenter.")
    val audioDisconnected = text("X3 音频已断开", "X3 audio disconnected.")
    val switchAudio = text("请把蓝牙音频切到 Enco X3", "Switch Bluetooth audio to Enco X3.")
    val audioChanged = text("音频设备已切换", "Audio device changed.")
    val singlePair = text("请只连接这一副耳机", "Connect only this pair of earbuds.")
    val sensorMissing = text("未找到 X3 头姿，请用手机准备", "No X3 motion sensor. Try Phone setup.")
    val sensorChanged = text("耳机传感器已更新", "Earbud sensor updated.")
    val motionRestricted = text("手机未开放读取，请重新准备", "Motion access unavailable. Run setup again.")
    val awaitingMotion = text("已接入 X3，等待角度", "X3 connected. Waiting for motion.")
    val allowNearby = text("请允许 Vela 访问附近设备", "Allow Vela to access Nearby devices.")
    val reconnectEarbuds = text("耳机连接变化，请重新连接", "Earbud connection changed. Reconnect to continue.")

    // Tracking history
    val manualStop = text("手动停止", "Stopped manually")
    val exitStop = text("离开或锁屏", "App left foreground or screen locked")
    val motionLost = text("头姿中断，已停止", "Head motion lost. Tracking stopped.")
    val motionStop = text("耳机输入中断", "Earbud input interrupted")
    val panUnexpected = text("水平未按预期转动，已停。请检查遮挡和握持方向", "Pan did not respond as expected. Check clearance and grip.")
    val tiltUnexpected = text("俯仰未按预期转动，已停。请检查上下活动空间", "Tilt did not respond as expected. Check vertical clearance.")
    val outsideLimits = text("云台超出跟随范围", "Gimbal outside tracking range.")
    val blocked = text("云台报警或动作未恢复，跟随已停止，请检查遮挡", "Gimbal warning or no response. Tracking stopped. Check clearance.")
    val angleJump = text("云台角度跳变，已停止", "Gimbal angle jumped. Tracking stopped.")
    val movementStop = text("云台动作异常", "Unexpected gimbal movement")
    val controlStalled = text("刷新中断，已停止", "Control updates stalled. Tracking stopped.")
    val feedbackLost = text("云台反馈中断，已停止", "Gimbal feedback lost. Tracking stopped.")
    val feedbackStop = text("反馈或刷新中断", "Feedback or control interrupted")
    val timerStop = text("准备会话结束", "Setup session ended")
    val sessionStop = text("本次跟随已停止", "Tracking stopped")
    val trackingInfo = text("%s · %.2f× · %.1f 秒", "%s · %.2f× · %.1f s")
    val averageAge = text("控制时头姿平均帧龄 %.1f ms", "Average sample age %.1f ms")
    val controlGap = text("控制间隔最大 ", "Longest control gap ")
    val cameraGap = text("反馈间隔最大 ", "Longest feedback gap ")
    val rmsError = text("停稳偏差 · 水平 %.1f°，俯仰 %.1f°", "Settled error · Pan %.1f°, tilt %.1f°")
    fun rmsExplanation(samples: Long) =
        if (english) "RMS error across $samples samples after holding the target for 1.5 seconds" else "目标保持 1.5 秒后，共 $samples 帧反馈的均方根偏差"
    val needStableFeedback = text(
        "停稳反馈不足。保持同一方向约 3 秒再查看。",
        "Too few stable samples. Hold still for about 3 seconds and check again."
    )
    val smooth = text("柔和", "Smooth")
    val natural = text("自然", "Natural")
    val quick = text("灵敏", "Quick")

    // Camera reports
    fun feedbackFrames(frames: Long) =
        if (english) "Gimbal feedback · $frames frames" else "云台反馈 $frames 帧"
    val meanFrequency = text("，平均 %.1f Hz", ", average %.1f Hz")
    fun latestFrame(age: Long) =
        if (english) ", last frame ${age} ms ago" else "，最近 ${age} 毫秒"
    val staleFeedback = text("，已中断", ", interrupted")
    fun feedbackCounts(duplicates: Long, rejected: Long, warnings: Long) =
        if (english) "Duplicates $duplicates · Invalid $rejected · Warnings $warnings" else "重复反馈包 $duplicates 个，异常帧 $rejected 个，状态警告 $warnings 次"
    fun feedbackLength(layout: Int) =
        if (english) "Last feedback size $layout bytes" else "最近云台反馈长度 $layout 字节"
    fun lastWarning(warning: String) =
        if (english) "Last warning · $warning" else "上次提醒 · $warning"
    fun motionCommands(commands: Long) =
        if (english) "Motion commands $commands" else "非中性摇杆指令 $commands 条"
    val pairingStart = text("正在连接 Pocket 3 蓝牙", "Connecting to Pocket 3 via Bluetooth…")
    val bluetoothStart = text("开始连接蓝牙", "Bluetooth connection started")
    val waitingPair = text("等待相机配对", "Waiting for camera pairing")
    val bluetoothReady = text("蓝牙就绪，等待配对", "Bluetooth ready, waiting for pairing")
    val approvePair = text("请在 Pocket 3 屏幕确认配对", "Confirm pairing on Pocket 3.")
    val cameraApproval = text("等待相机端确认", "Waiting for camera confirmation")
    val readingWifi = text("配对完成，正在取得相机网络", "Paired. Getting camera Wi-Fi details…")
    val pairAccepted = text("配对通过", "Pairing accepted")
    val wakeWifi = text("正在唤醒相机 Wi-Fi", "Waking up camera Wi-Fi…")
    val wifiDetails = text("已取得相机网络信息", "Received camera network details")
    val joinWifi = text("请在系统提示中加入相机 Wi-Fi", "Join the camera Wi-Fi when prompted.")
    val wifiPrompt = text("等待系统加入 Wi-Fi", "Waiting for Wi-Fi approval")
    val joiningCamera = text("已连相机 Wi-Fi，正在握手", "Wi-Fi connected. Establishing camera link…")
    val wifiConnected = text("Wi-Fi 已连接", "Wi-Fi connected")
    val waitTelemetry = text("链路已连，等待云台角度", "Connected. Waiting for gimbal angles…")
    val handshake = text("云台通信握手完成", "Gimbal link established")
    val wifiUnavailable = text("未加入相机网络，请确认 Wi-Fi 提示", "Camera Wi-Fi unavailable. Check the Wi-Fi prompt.")
    val joinFailed = text("未加入 Wi-Fi", "Could not join Wi-Fi")
    val wifiLost = text("相机 Wi-Fi 已断开", "Camera Wi-Fi disconnected.")
    val wifiDisconnected = text("Wi-Fi 断开", "Wi-Fi disconnected")
    val pairDeclined = text("相机未接受连接，请检查相机屏幕", "Camera declined the connection. Check its screen.")
    val rejectedPair = text("配对未通过", "Pairing declined")
    val missingWifi = text(
        "相机未提供网络信息，请断开其他控制应用后重试",
        "No camera network details. Close other camera apps and try again."
    )
    val missingDetails = text("未取得网络信息", "Network details unavailable")
    val noLink = text("云台链路未建立，请检查相机连接", "Gimbal link failed. Check the camera connection.")
    val handshakeFailed = text("云台通信握手失败", "Gimbal handshake failed")
    val invalidPose = text("未收到有效云台角度，已断开", "No valid gimbal angles. Disconnected.")
    val noPose = text("未收到有效云台角度", "No valid gimbal angles")
    val pairingExpired = text("配对超时，请检查相机上的确认提示", "Pairing timed out. Check the prompt on the camera.")
    val pairTimeout = text("配对超时", "Pairing timed out")
    val connectFailed = text("连接失败，请检查蓝牙和 Wi-Fi 权限", "Could not connect. Check Bluetooth and Wi-Fi permissions.")
    val permissionsFailed = text("连接或授权失败", "Connection or permission failed")
    val closedLocally = text("本机结束连接", "Disconnected locally")
    val manualStart = text("手动开始跟随", "Tracking started manually")
    val stageTiming = text("%4.1f 秒   %s", "%4.1f s   %s")
    val cameraEnded = text("Pocket 3 · 已结束", "Pocket 3 · Session ended")
    val cameraSession = text("Pocket 3 · 本次连接", "Pocket 3 · Current session")

    // Gimbal and Bluetooth
    val wrongSize = text("云台反馈长度未识别", "Unknown gimbal feedback size")
    val formatChanged = text("云台反馈格式已变化", "Gimbal feedback format changed")
    val modeUnknown = text("未确认云台模式，请在相机上选择跟随", "Check that the camera is in Follow mode.")
    val invalidAngle = text("云台角度无效", "Invalid gimbal angle")
    val feedbackTiming = text("云台反馈时序异常", "Unexpected feedback timing")
    val warning = text("云台状态警告", "Gimbal status warning")
    val gimbalLost = text("云台已断开，请重新连接", "Gimbal disconnected. Reconnect to continue.")
    val idle = text("待机", "Idle")
    val waitingGimbal = text("等待云台角度", "Waiting for gimbal angles")
    val stopped = text("已停止", "Stopped")
    val outsideRange = text("角度超出范围，已停止", "Angle out of range. Tracking stopped.")
    val bleTimeout = text(
        "相机蓝牙响应超时，请检查距离和其他控制应用",
        "Bluetooth timed out. Move closer and close other camera apps."
    )
    val bleFailed = text("无法建立相机蓝牙连接", "Could not establish a Bluetooth link to the camera.")
    val blePermission = text("无法连接相机，请检查蓝牙权限", "Camera unavailable. Check Bluetooth access.")
    val bleInterrupted = text("相机蓝牙操作中断，请重新连接", "Camera Bluetooth interrupted. Reconnect to continue.")
    val tooShort = text("相机蓝牙通道容量不足，请重新连接", "Bluetooth packet size too small. Reconnect to continue.")
    val bleWrite = text("相机蓝牙发送失败", "Could not send data to the camera.")
    val bleBusy = text("相机蓝牙正忙，未发送", "Camera Bluetooth busy. Nothing sent.")
    val noChannel = text("无法打开相机的配对通道", "Could not open the camera pairing channel.")
    val noDescriptor = text("相机蓝牙缺少通知开关", "Camera notification descriptor missing.")
    val notifyFailed = text("相机蓝牙订阅未启动", "Camera Bluetooth subscription failed to start.")
    fun bleLost(status: Int) =
        if (english) "Camera Bluetooth disconnected · $status" else "相机蓝牙断开 · $status"
    val mtuFailed = text("相机蓝牙未能协商数据长度", "Camera Bluetooth packet size negotiation failed.")
    val mtuSmall = text("相机蓝牙数据长度不足", "Camera Bluetooth packet size too small.")
    val noDiscovery = text("相机服务查询未启动", "Camera service discovery did not start.")
    val unmatched = text("找不到匹配的相机蓝牙通道", "No matching camera Bluetooth channel.")
    val noNotifications = text("相机没有通知通道", "Camera notification channel missing.")
    fun subscriptionDeclined(status: Int) =
        if (english) "Camera declined Bluetooth notifications · $status" else "相机拒绝蓝牙订阅 · $status"
    fun writeFailed(status: Int) =
        if (english) "Camera Bluetooth write failed · $status" else "相机蓝牙写入失败 · $status"
    val outOfOrder = text("相机蓝牙应答顺序异常", "Unexpected Bluetooth reply order.")

    // Device picker
    val scanFailed = text("未能搜索，请检查蓝牙是否开启", "Scan failed. Check that Bluetooth is on.")
    val noCamera = text(
        "没有发现 Pocket 3。请靠近已开机的相机，断开其他控制应用后重试。",
        "No Pocket 3 found. Move closer to the powered-on camera, close other control apps and try again."
    )
    val scanFinished = text("搜索结束，点选你的相机。", "Scan complete. Select your camera.")
    val enableBluetooth = text("请打开蓝牙并允许附近设备权限", "Enable Bluetooth and allow Nearby devices.")
    val close = text("关闭", "Close")

    val language = text("界面语言", "Language")
    val languageHint = text("请先结束当前连接，再切换语言。", "Disconnect devices before changing language.")
    val switchLanguage = text("English", "简体中文")
    val setupStages = if (english) listOf("Earbuds", "Calibrate", "Camera", "Track")
        else listOf("耳机", "校准", "相机", "跟随")
    val needSetup = text("读不到角度？", "No motion data?")
    val progressLabel = text("当前步骤", "Current step")
    val defaults = text("恢复推荐", "Reset")
    val defaultHint = text("已选推荐设置，保存后生效", "Recommended settings selected. Tap Save to apply.")
    val gainHint = text("转头 20°，镜头目标约 %s°", "A 20° turn sets a %s° pan target")
    val notificationsOff = text("通知未开启，已保留前台模式", "Notifications are off. Tracking stays in the foreground.")
    val calibrationPrompts = listOf(faceCue, rightCue, leftCue, returnCue, upCue, downCue, returnCue)
    val calibrationSteps = listOf(facing, turningRight, turningLeft, recenter, lookingUp, lookingDown, recenter)
    fun progress(step: Int, total: Int) =
        if (english) "Step $step of $total" else "第 $step 步  /  $total"
}

@Volatile
internal var words = AppText(english = false)
    private set

internal fun chooseEnglish(enabled: Boolean) {
    if (enabled != words.english) words = AppText(enabled)
}
