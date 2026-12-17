# 后台播放自发断流修复

**根因**：后台流签名续期遇休眠漂移或单次失败即停摆；热替换可能漏更音轨，旧请求晚到报错又会误判新线路失效；断流空闲后唤醒/无线锁被释放，熄屏重连被系统休眠打断；libmpv 会把中途断流误判为播完。

**方案**：
- `ActivePlaybackHost.kt`、`StreamRecoveryPolicy.kt`：墙钟补偿并退避续期、流缓存限期失效、拉流保活唤醒与无线锁、断网恢复后自动续播。
- `Media3SourceFactory.kt`、`CdnRoutes.kt`、`Media3PlaylistSync.kt`：音轨全量热替换、旧请求无污染重试新址、补齐可恢复断流类型。
- `MpvConfig.kt`、`MpvPlaybackEngine.kt`：开启底层断线重连，将中途断流转入恢复并续租锁。
