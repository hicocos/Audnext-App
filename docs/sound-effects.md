# 本机音效

在播放器底栏点三根竖条的音效图标。也可以从「我的 → 应用设置 → 播放 → 音效」进入。点选预设就能试听，点「恢复原声」关闭。每次使用一种预设，选择按本机账号保存。

| 音效 | 适合的场景 |
| --- | --- |
| 超重低音 | 加强鼓点和低频的厚度 |
| 清澈人声 | 减少低频浑浊感，听清咬字 |
| 音量均衡 | 缩小轻声对白和高音量片段的差距 |
| 底噪抑制 | 减弱停顿期间的轻微底噪 |
| 助眠音效 | 柔化高频和突响，可搭配睡眠定时 |
| 人声聚焦 | 对白居中的立体声节目，减弱左右两侧的伴奏 |
| 高频提亮 | 改善录音偏闷的听感 |
| 深沉抒情 | 增加中低频暖意，减轻齿音 |
| 宽广声场 | 拓宽双声道声场，单声道加入轻微反射声 |
| 现场环境 | 短促的房间反射声 |
| 剧院混响 | 更绵长的大厅混响 |
| 山谷混响 | 间隔较长、能听到重复的回声 |
| 恐怖悬疑 | 暗一些的音色和带衰减的回声 |

「快节奏」与应用设置里的「跳过静音」共用开关。它可以搭配任一音效，恢复原声时也保留这个开关的选择。

底噪抑制会减弱轻微的环境声。居中的伴奏仍会保留，高频提亮也只能调整原录音已有的频率。

## 播放链路

应用复用 [AndroidX Media3 1.11.2](https://github.com/androidx/media/tree/1.11.2)（Apache-2.0）。在线直放、HLS 和已授权的离线播放共用这一条链路。音效只处理本机解码后的声音，无需联网、录音权限或额外模型，不改变源文件、站点权限和同步协议。

- [DefaultAudioSink](https://github.com/androidx/media/blob/1.11.2/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/audio/DefaultAudioSink.java) 在默认的静音跳过、倍速处理之前运行 [SoundEffectProcessor](../mobile/src/main/java/com/audnext/reader/playback/SoundEffectProcessor.kt)。
- [PcmEffects](../mobile/src/main/java/com/audnext/reader/playback/PcmEffects.kt) 用 Kotlin 实现滤波、动态控制、声道混合与延迟反馈。高通和峰值均衡使用 [Audio EQ Cookbook](https://github.com/WebAudio/Audio-EQ-Cookbook/blob/main/Audio-EQ-Cookbook.txt) 的标准公式。
- 支持 8 至 192 kHz 的 16 位单声道或双声道 PCM。其他格式直接通过。原声模式保持样本不变，切换时短暂渐变，跳转或重新配置时清空回声。音效本身不增减帧数，整书时间轴保持不变。
