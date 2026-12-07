# core/playback MAP
src: core/playback/src/main/java/com/smdaf/app/feature/video/player/ (包名仍在 feature.video.player)

INVARIANTS
- 隔离守卫(PlaybackBoundaryTest): engine/media3/ 与 engine/mpv/ 严禁互引或跨引对方 SDK；stream/ 与 ui/ 零 Media3/MPV 依赖。
- 克制抽象: 宿主与双内核仅保留 engine/PlaybackEngine 薄契约，禁冗余代理/碎拆；搬迁旧代码优先复制移动再增量改。
- Media3 线程: ExoPlayer 变更限 applicationLooper，回调内须经 Handler.post。
- libmpv 线程与表面: 原生回调须 mainHandler.post；detachSurface 前必先 vo=null + force-window=no 并校验 activeToken；默认 MEDIA3 零加载 libmpv.so。
- 表面分工: 经根舞台 SharedPlayerSurfaceHost 统一承接详情页/全屏/小窗：双内核稳态详情页与全屏统一使用 SurfaceView 硬件直出（保留原始色彩、10-bit/HDR 链路与系统画质增强），仅过渡动画、悬浮小窗与隐藏防穿帮态切 TextureView。
- 字节码与清单坑: libmpv AAR 为 Java 21 字节码，纯逻辑须留在不实现 MPVLib 接口的类(MpvConfig/MpvTrackPlanner)以兼容 JDK 17 单测；PlaybackService 全限定名绑定 app/AndroidManifest.xml 不可改包。

VERIFY
.\scripts\test\scope.ps1 video,settings,bilibili [-Apk]
