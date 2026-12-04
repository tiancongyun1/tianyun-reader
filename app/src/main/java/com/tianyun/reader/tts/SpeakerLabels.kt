package com.tianyun.reader.tts

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * AISHELL-3 说话人语义标签。
 *
 * 数据来源：AISHELL-3 官方语料库附带的 spk-info.txt（Apache-2.0），
 * 格式 `SSB编号 \t 年龄段 \t 性别 \t 口音`。官方定义为：
 *   A <14 岁 / B 14-25 岁 / C 26-40 岁 / D >41 岁；female/male；north/south/others。
 *
 * 我们用的 AIShell3 语音包是官方 train 划分的 174 位说话人（test 44 位不进模型），
 * 174 个编号全部能在 spk-info.txt 里查到，无缺失。
 *
 * 注意：标签只描述说话人的客观属性（年龄/性别/口音），
 * 不承诺"萝莉/霸道总裁"这类主观角色感——那需要试听确认。
 */
object SpeakerLabels {

    data class Info(
        val ssb: String,
        val age: String,
        val gender: String,
        val accent: String
    ) {
        /** 年龄段中文（按官方定义，A 是 <14 岁儿童，D 才是 >41 岁中老年） */
        val ageLabel: String
            get() = when (age) {
                "A" -> "少年"
                "B" -> "青年"
                "C" -> "成年"
                "D" -> "中老年"
                else -> "未知"
            }

        val ageRange: String
            get() = when (age) {
                "A" -> "14岁以下"
                "B" -> "14-25岁"
                "C" -> "26-40岁"
                "D" -> "41岁以上"
                else -> "未知"
            }

        val genderLabel: String get() = if (gender == "male") "男声" else "女声"

        val accentLabel: String
            get() = when (accent) {
                "north" -> "北方"
                "south" -> "南方"
                "others" -> "其他"
                else -> ""
            }

        /** 短标签：青年女声·北方 */
        val short: String
            get() = buildString {
                append(ageLabel).append(genderLabel)
                if (accentLabel.isNotEmpty()) append('·').append(accentLabel)
            }

        /** 完整说明：青年女声 · 14-25岁 · 北方口音 */
        val detail: String
            get() = "$ageLabel$genderLabel · $ageRange · ${accentLabel}口音"

        /**
         * 网文角色建议：按客观年龄+性别给出的语义名，
         * 只是"建议"，实际音色仍需试听，不假装精确匹配。
         */
        val roleHint: String
            get() = when {
                age == "A" && gender == "female" -> "童声/小萝莉"
                age == "A" -> "童声/小正太"
                age == "B" && gender == "female" -> "少女/师妹"
                age == "B" -> "少年/少侠"
                age == "C" && gender == "female" -> "成年女声/大女主"
                age == "C" -> "成年男声/男主"
                age == "D" && gender == "female" -> "成熟女声/长辈"
                age == "D" -> "成熟男声/长老"
                else -> genderLabel
            }
    }

    @Volatile
    private var cached: Map<String, Info>? = null

    /** 读取 assets/tts/spk-info.txt，解析失败返回空表（调用方降级为裸编号） */
    fun all(context: Context): Map<String, Info> {
        cached?.let { return it }
        val map = LinkedHashMap<String, Info>()
        try {
            context.assets.open("tts/spk-info.txt").use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).useLines { lines ->
                    lines.forEach { line ->
                        val trimmed = line.trim()
                        if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
                        val p = trimmed.split(Regex("\\s+"))
                        if (p.size >= 4 && p[0].startsWith("SSB")) {
                            map[p[0]] = Info(p[0], p[1], p[2], p[3])
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            // 元数据缺失不影响听书，退回裸编号
        }
        cached = map
        return map
    }

    fun info(context: Context, ssb: String): Info? = all(context)[ssb]

    /** 下拉列表用：SSB0005 · 青年女声·北方 */
    fun display(context: Context, ssb: String): String {
        val i = info(context, ssb) ?: return ssb
        return "$ssb · ${i.short}"
    }

    /**
     * 一键分配：旁白选成年女声，对白选青年男声（性别不同才好分辨）。
     * 找不到对应属性时退回第 0 / 第 1 个说话人，保证一定能用。
     */
    fun autoAssign(context: Context, speakers: List<String>): Pair<Int, Int> {
        if (speakers.isEmpty()) return -1 to -1
        val infos = all(context)
        val main = speakers.indexOfFirst { s ->
            infos[s]?.let { it.age == "C" && it.gender == "female" } == true
        }.takeIf { it >= 0 }
            ?: speakers.indexOfFirst { s -> infos[s]?.gender == "female" }.takeIf { it >= 0 }
            ?: 0
        val dialogue = speakers.indexOfFirst { s ->
            infos[s]?.let { it.age == "B" && it.gender == "male" } == true
        }.takeIf { it >= 0 && it != main }
            ?: speakers.indexOfFirst { s -> infos[s]?.gender == "male" && speakers.indexOf(s) != main }
                .takeIf { it >= 0 }
            ?: (if (main == 0) 1 else 0).coerceAtMost(speakers.lastIndex)
        return main to dialogue
    }

    /** 按性别+年龄段筛选说话人索引（任一项为空表示不限） */
    fun filter(
        context: Context,
        speakers: List<String>,
        gender: String? = null,
        age: String? = null
    ): List<Int> {
        val infos = all(context)
        return speakers.indices.filter { i ->
            val info = infos[speakers[i]] ?: return@filter false
            (gender == null || info.gender == gender) && (age == null || info.age == age)
        }
    }
}
