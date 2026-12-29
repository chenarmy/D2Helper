package com.d2pulse.app.domain

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

// ---- 从 Valve / OpenDota 的原始 JSON 里取值（两类接口的字段有时是数字、有时是字符串，统一按数字读）----

fun JsonElement?.asObjectOrNull(): JsonObject? = this as? JsonObject
fun JsonElement?.asArrayOrNull(): JsonArray? = this as? JsonArray

/** JsonNull 当作"没有这个值"：Valve 的空字段是 null，直接读会得到字面量 "null" */
private fun JsonElement?.primitiveOrNull(): JsonPrimitive? = (this as? JsonPrimitive)?.takeUnless { it is JsonNull }

/** 数字（整数 / 小数 / 数字字符串）；不是数字时为 null */
fun JsonElement?.numOrNull(): Double? = primitiveOrNull()?.doubleOrNull

fun JsonElement?.textOrNull(): String? = primitiveOrNull()?.contentOrNull

/** 布尔：真正的 true / false，或者 "true" / "false" 字符串 */
fun JsonElement?.flagOrNull(): Boolean? {
    val p = primitiveOrNull() ?: return null
    return p.booleanOrNull ?: when (p.contentOrNull?.lowercase()) {
        "true" -> true
        "false" -> false
        else -> null
    }
}

fun JsonObject.obj(key: String): JsonObject? = this[key].asObjectOrNull()
fun JsonObject.arr(key: String): JsonArray? = this[key].asArrayOrNull()
fun JsonObject.strOrNull(key: String): String? = this[key].textOrNull()
fun JsonObject.numOrNull(key: String): Double? = this[key].numOrNull()
fun JsonObject.intOrNull(key: String): Int? = this[key].numOrNull()?.toInt()
fun JsonObject.longOrNull(key: String): Long? = this[key].numOrNull()?.toLong()
fun JsonObject.boolOrNull(key: String): Boolean? = this[key].flagOrNull()

/** JS 的 Number(x)：数字原样、字符串解析、其它为 NaN */
fun jsNumber(v: Any?): Double = when (v) {
    null -> Double.NaN
    is Number -> v.toDouble()
    is String -> v.trim().let { if (it.isEmpty()) 0.0 else it.toDoubleOrNull() ?: Double.NaN }
    is Boolean -> if (v) 1.0 else 0.0
    else -> Double.NaN
}

/** JS 的 Math.round（.5 向正无穷方向取整，-12.5 → -12）；kotlin.math.round 是"远离零"，负数会差 1 */
fun jsRound(v: Double): Long = Math.round(v)

/** JS 的 Number(x) || 0：不是数字按 0 算 */
fun jsNum(v: JsonElement?): Double = v.numOrNull()?.takeIf { !it.isNaN() } ?: 0.0

/**
 * JS 的"真值"（服务端用 Boolean(x)）：null / false / 0 / "" 为假，其余为真。
 * 注意 JS 里非空字符串都是真（"false" / "0" 也算真），只有真正的布尔 / 数字才看值。
 */
fun JsonElement?.jsTruthy(): Boolean = when (val v = this) {
    null, is JsonNull -> false
    is JsonPrimitive -> if (v.isString) v.content.isNotEmpty() else v.booleanOrNull ?: (v.doubleOrNull?.let { it != 0.0 } ?: true)
    else -> true
}

/** JS 的 String(x)：字符串原样，数字 / 布尔写成文字；没有这个值时为 null */
fun JsonElement?.jsStringOrNull(): String? = (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content

/** 保留一位小数（和服务端 round(n * 10) / 10 逐位一致） */
fun round1(v: Double): Double = Math.round(v * 10.0) / 10.0

/** 百分比保留一位（服务端的 Math.round(part / total * 1000) / 10）：胜率、选择率都按这个算 */
fun rate1(part: Number, total: Number): Double = Math.round(part.toDouble() / total.toDouble() * 1000.0) / 10.0

/**
 * Valve 文本的通用处理（英雄 / 物品共用）。没有副作用，和服务端 textUtil.js 逐条对应。
 * 三个原生端各有一份同样的实现，公式改动时四处同步。
 */
object TextUtil {
    // ---- 定位 / 位置 / 段位的中文标签 ----
    val ROLE_LABELS = listOf("核心", "辅助", "爆发", "控制", "打野", "耐久", "逃生", "先手")
    val OD_ROLE_LABELS = mapOf(
        "Carry" to "核心", "Support" to "辅助", "Nuker" to "爆发", "Disabler" to "控制",
        "Jungler" to "打野", "Durable" to "耐久", "Escape" to "逃生", "Initiator" to "先手"
    )
    val POSITION_LABELS = mapOf(1 to "优势路", 2 to "中路", 3 to "劣势路", 4 to "半辅助", 5 to "纯辅助")
    const val BRACKET_ALL_LABEL = "全部段位"

    /** 段位的中文：all → 全部段位，1~8 → 先锋…冠绝 */
    fun bracketLabel(bracket: Any?): String {
        val key = bracket?.toString() ?: "all"
        if (key == "all") return BRACKET_ALL_LABEL
        return DotaMeta.BRACKET_NAMES.getOrNull((key.toIntOrNull() ?: 0) - 1) ?: key
    }

    private val BR_RE = Regex("<\\s*br\\s*/?\\s*>", RegexOption.IGNORE_CASE)
    private val BLOCK_CLOSE_RE = Regex("</(p|div|h\\d|li)>", RegexOption.IGNORE_CASE)
    private val TAG_RE = Regex("<[^>]+>")
    private val SPACE_NL_RE = Regex("[ \\t]*\\n[ \\t]*")
    private val MANY_NL_RE = Regex("\\n{3,}")

    /** 去掉 Valve 文本里的 HTML 标签，换行保留成 \n */
    fun stripHtml(text: String?): String {
        var s = text.orEmpty()
        s = BR_RE.replace(s, "\n")
        s = BLOCK_CLOSE_RE.replace(s, "\n")
        s = TAG_RE.replace(s, "")
        s = s.replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            // Valve 文本里的 %% 是转义的百分号
            .replace("%%", "%")
        s = SPACE_NL_RE.replace(s, "\n")
        s = MANY_NL_RE.replace(s, "\n\n")
        return s.trim()
    }

    /**
     * 数值写成界面上的样子：整数不带小数，其余保留一位。
     * 和 JS 的 String(Math.round(n * 10) / 10) 一样，四舍五入后正好是整数时也不带 ".0"。
     */
    fun fmtNum(v: Double?): String {
        if (v == null || !v.isFinite()) return ""
        if (v == Math.floor(v) && kotlin.math.abs(v) < 1e15) return v.toLong().toString()
        val r = Math.round(v * 10.0)
        val sign = if (r < 0) "-" else ""
        val whole = kotlin.math.abs(r / 10)
        val frac = kotlin.math.abs(r % 10)
        return if (frac == 0L) "$sign$whole" else "$sign$whole.$frac"
    }

    /** 数字 / 数字字符串都行（JS 的 fmtNum 对字符串也会先 Number()） */
    fun fmtNum(raw: Any?): String {
        val n = jsNumber(raw)
        return if (n.isNaN()) "" else fmtNum(n)
    }

    /**
     * Valve 的属性标题里可以用 $key 引用同一个技能 / 物品的其它数值（"+$damage" → "+9"）。
     * 引用的名字找不到时用这条数值自己的值，再找不到就去掉 $
     */
    fun resolveHeader(header: String?, specialValues: JsonArray?, self: JsonObject?): String {
        val values = specialValues.orEmpty()
        return DOLLAR_KEY_RE.replace(header.orEmpty()) { m ->
            val key = m.groupValues[1]
            val s = values.firstOrNull { it.asObjectOrNull()?.strOrNull("name") == key }?.asObjectOrNull()
                ?: self?.takeIf { it.strOrNull("name") == key }
            val sVals = s?.arr("values_float")
            if (s != null && !sVals.isNullOrEmpty()) {
                return@replace fmtNum(sVals[0].numOrNull()) + if (s.boolOrNull("is_percentage") == true) "%" else ""
            }
            val selfVals = self?.arr("values_float")
            if (self != null && !selfVals.isNullOrEmpty()) fmtNum(selfVals[0].numOrNull()) else ""
        }
    }

    /** 天赋 / 技能文本里的 {s:key} 占位：先看天赋自己的数值，再看它在哪个技能的加成里，最后看同名数值 */
    fun talentValue(talent: JsonObject?, key: String, abilities: JsonArray?): Double? {
        val own = talent?.arr("special_values")?.firstOrNull { it.asObjectOrNull()?.strOrNull("name") == key }?.asObjectOrNull()
        val ownVals = own?.arr("values_float")
        // 和 JS 一样：找到了就以它为准（值为 null 时返回 null → 页面上显示 ?），不再往下找
        if (!ownVals.isNullOrEmpty()) return ownVals[0].numOrNull()
        val talentName = talent?.strOrNull("name")
        if (talentName != null) {
            for (a in abilities.orEmpty()) {
                val sv = a.asObjectOrNull()?.arr("special_values") ?: continue
                for (el in sv) {
                    val bonuses = el.asObjectOrNull()?.arr("bonuses") ?: continue
                    val hit = bonuses.asSequence().mapNotNull { it.asObjectOrNull() }.firstOrNull { it.strOrNull("name") == talentName } ?: continue
                    // value 为 0 也是有效值（例如把冷却加成归零），只排除"没有这个字段"
                    if (hit.containsKey("value")) return hit["value"].numOrNull()
                }
            }
        }
        for (a in abilities.orEmpty()) {
            val s = a.asObjectOrNull()?.arr("special_values")
                ?.firstOrNull { it.asObjectOrNull()?.strOrNull("name") == key }?.asObjectOrNull()
            val vals = s?.arr("values_float")
            if (!vals.isNullOrEmpty()) return vals[0].numOrNull()
        }
        return null
    }

    /** 天赋文字："+{s:value} 攻击力" → "+12 攻击力"；找不到数值时占位换成 ? */
    fun resolveTalentText(talent: JsonObject?, abilities: JsonArray?): String {
        val template = talent?.strOrNull("name_loc").orEmpty()
        return TALENT_TOKEN_RE.replace(template) { m ->
            val v = talentValue(talent, m.groupValues[1], abilities)
            if (v == null) "?" else fmtNum(v)
        }
    }

    /** 技能 / 物品描述里的 %key% 占位（按选中的等级取值；等级超出范围按最高级）。名字不区分大小写 */
    fun resolveDesc(template: String?, specialValues: JsonArray?, level: Any? = 1): String {
        val n = jsNumber(level)
        val lv = maxOf(1, Math.floor(if (n.isNaN() || n == 0.0) 1.0 else n).toInt())
        val list = specialValues.orEmpty().mapNotNull { it.asObjectOrNull() }
            .map { (it.strOrNull("name") ?: "").lowercase() to it }
        return PERCENT_KEY_RE.replace(template.orEmpty()) { m ->
            val key = m.groupValues[1]
            val s = list.firstOrNull { it.first == key.lowercase() }?.second ?: return@replace m.value
            val vals = s.arr("values_float")
            val v = if (vals.isNullOrEmpty()) null else vals[minOf(lv, vals.size) - 1].numOrNull()
            if (v == null) return@replace m.value
            fmtNum(v) + if (s.boolOrNull("is_percentage") == true) "%" else ""
        }
    }

    /** Valve 物品属性标题里 $ 后面的统计类型 → 中文（"+$str" 这一行显示成 "+30 力量"） */
    val ITEM_STAT_LABELS = mapOf(
        "str" to "力量", "agi" to "敏捷", "int" to "智力", "all" to "全属性", "selected_attrib" to "所选属性",
        "damage" to "攻击力", "armor" to "护甲", "health" to "生命值", "hp_regen" to "生命恢复", "hp_regen_amp" to "生命恢复",
        "mana" to "魔法值", "mana_regen" to "魔法恢复", "attack" to "攻击速度", "attack_speed" to "攻击速度",
        "move_speed" to "移动速度", "spell_resist" to "魔法抗性", "lifesteal" to "吸血", "spell_lifesteal" to "技能吸血",
        "evasion" to "闪避", "cast_range" to "施法距离", "attack_range" to "攻击距离", "attack_range_melee" to "攻击距离（近战英雄）",
        "cooldown_reduction" to "冷却时间减少", "restoration_amp" to "恢复增强", "projectile_speed" to "弹道速度",
        "aoe_bonus" to "作用范围加成", "bonus_aoe" to "作用范围加成"
    )

    data class ItemStatRow(val label: String, val values: List<String>)

    /**
     * 物品的一行属性整理成 { label, values }：去掉标签 / 冒号 / 加号（加号挪到数值前面），
     * "+$str" 这种只有统计类型的标题换成中文名，"$xxx" 出现在文字中间时换成数值
     */
    fun itemStatRow(s: JsonObject, specialValues: JsonArray?): ItemStatRow {
        val raw = stripHtml(s.strOrNull("heading_loc"))
        val onlyToken = ONLY_TOKEN_RE.find(raw)
        val plus = raw.startsWith("+")
        val nums = s.arr("values_float").orEmpty().mapNotNull { it.numOrNull() }
        val pct = s.boolOrNull("is_percentage") == true
        if (onlyToken != null) {
            val token = onlyToken.groupValues[1]
            return ItemStatRow(
                label = ITEM_STAT_LABELS[token] ?: token,
                values = nums.map { (if (plus) "+" else "") + fmtNum(it) + (if (pct) "%" else "") }
            )
        }
        val label = resolveHeader(raw, specialValues, s)
            .replace(LEADING_PLUS_RE, "")
            .replace(TRAILING_COLON_RE, "")
            .trim()
        val values = nums.map { v ->
            val text = fmtNum(v)
            (if (plus && !SIGNED_RE.containsMatchIn(text)) "+" else "") + text + (if (pct) "%" else "")
        }
        return ItemStatRow(label, values)
    }

    private val DOLLAR_KEY_RE = Regex("\\$([a-zA-Z_0-9]+)")
    private val TALENT_TOKEN_RE = Regex("\\{s:([^}]+)\\}")

    /** 描述里的 %key% 占位 */
    val PERCENT_KEY_RE = Regex("%([a-zA-Z_0-9]+)%")
    private val ONLY_TOKEN_RE = Regex("^\\+?\\$([a-zA-Z_0-9]+)$")
    private val LEADING_PLUS_RE = Regex("^\\+")
    private val TRAILING_COLON_RE = Regex("[:：]$")
    private val SIGNED_RE = Regex("^[+-]")

    /**
     * 页面上按选中的等级把描述里的 %key% 换成数值（和 H5 的 resolveDescLevel 一致）：
     * [special] 里每条的 [SpecialValue.values] 已经是格式化好的文字（百分数自带 %）。
     */
    fun resolveDescLevel(template: String, special: List<SpecialValue>, level: Int): String {
        val lv = maxOf(1, Math.floor(jsNumber(level)).toInt())
        val list = special.map { it.key.lowercase() to it }
        return PERCENT_KEY_RE.replace(template) { m ->
            val hit = list.firstOrNull { it.first == m.groupValues[1].lowercase() }?.second ?: return@replace m.value
            if (hit.values.isEmpty()) m.value else hit.values[minOf(lv, hit.values.size) - 1]
        }
    }

    private val BEHAVIOR_ZH = listOf(
        "Unit Target" to "单位目标", "Point Target" to "点目标", "Vector Target" to "矢量目标", "No Target" to "无目标",
        "AOE" to "范围", "Aura" to "光环", "Channelled" to "持续施法", "Toggled" to "切换", "Passive" to "被动"
    )
    private val DMG_ZH = mapOf("Physical" to "物理", "Magical" to "魔法", "Pure" to "纯粹")

    /** OpenDota 的英文施法方式（"Point Target"、"Passive"…）→ 中文，多个用 · 连接 */
    fun behaviorZh(behavior: String?): String {
        val s = behavior.orEmpty()
        if (s.isEmpty()) return ""
        return BEHAVIOR_ZH.filter { s.contains(it.first) }.joinToString(" · ") { it.second }
    }

    fun damageTypeZh(dmgType: String?): String = DMG_ZH[dmgType.orEmpty()] ?: ""
}
