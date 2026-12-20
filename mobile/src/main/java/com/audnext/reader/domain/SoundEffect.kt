package com.audnext.reader.domain

/** Only the stable key is stored, so renaming a preset never invalidates other preferences. */
enum class SoundEffect(val key: String, val label: String, val tip: String) {
    ORIGINAL("original", "原声", "保留录音原有的音色"),
    BASS("bass", "超重低音", "增强鼓点力度，让低音更浑厚"),
    CLEAR("clear", "清澈人声", "减轻低频浑浊感，听清咬字"),
    LEVEL("level", "音量均衡", "减小对白与配乐之间的音量差"),
    QUIET("quiet", "底噪抑制", "减弱说话间隙的轻微杂音"),
    SLEEP("sleep", "助眠音效", "柔化高音，压低突然响起的声音"),
    FOCUS("focus", "人声聚焦", "突出居中对白，减弱两侧的伴奏"),
    BRIGHT("bright", "高频提亮", "让偏闷的录音更明亮"),
    WARM("warm", "深沉抒情", "增添中低频的暖意，柔化齿音"),
    WIDE("wide", "宽广声场", "拓宽立体声，单声道加入轻微回响"),
    LIVE("live", "现场环境", "短促的反射声，像在小剧场前排"),
    THEATER("theater", "剧院混响", "让声音在大厅里自然延展"),
    VALLEY("valley", "山谷混响", "拉长回声，营造空旷的山谷感"),
    SUSPENSE("suspense", "恐怖悬疑", "压暗音色，加入低沉的回声");

    companion object {
        val presets = entries.filterNot { it == ORIGINAL }

        fun from(key: String) = entries.find { it.key == key } ?: ORIGINAL
    }
}
