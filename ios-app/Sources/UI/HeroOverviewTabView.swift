import SwiftUI

/// 英雄资料的"概况"页签：基本属性（等级 1~30，见 HeroLibrary.statsAtLevel）、技能、天赋、背景故事
struct HeroOverviewTabView: View {
    let info: HeroInfo
    @Binding var level: Int
    @Binding var abilityIndex: Int
    let theme: ArcoTheme

    /// 技能图标的键名：按 OpenDota 的顺序 Q W E R，后面是 D F G（终极技能固定写 R，先天写"先天"，次级不写）
    private static let keyOf = ["Q", "W", "E", "R", "D", "F", "G"]

    private var selected: HeroAbility {
        let list = info.abilities
        guard !list.isEmpty else { return HeroAbility.empty }
        return list[min(max(0, abilityIndex), list.count - 1)]
    }

    var body: some View {
        VStack(spacing: 12) {
            statsCard
            abilitiesCard
            if !info.talents.isEmpty { talentsCard }
            if !info.bio.isEmpty { bioCard }
        }
    }

    // MARK: - 基本属性

    private var statsCard: some View {
        ArcoCard(theme: theme, spacing: 10) {
            CardCaption(title: "基本属性", aside: "\(info.primaryAttrLabel)英雄 · 成长按等级计算", theme: theme)
            levelRow
            let s = HeroLibrary.statsAtLevel(info.base, level: level)
            attrBar("血量", value: "\(s.health)", fraction: CGFloat(s.health) / 4200)
            attrBar("魔法", value: "\(s.mana)", fraction: CGFloat(s.mana) / 2400)
            attrCards(s)
            LazyVGrid(columns: [GridItem(.flexible(), spacing: 14), GridItem(.flexible(), spacing: 14)], alignment: .leading, spacing: 0) {
                StatLineView(label: "攻击力", value: "\(s.damageMin)-\(s.damageMax)", theme: theme)
                StatLineView(label: "护甲", value: HeroLibrary.fmtNum(s.armor), theme: theme)
                StatLineView(label: "魔法抗性", value: "\(HeroLibrary.fmtNum(s.magicResist))%", theme: theme)
                StatLineView(label: "攻击速度", value: "\(HeroLibrary.fmtNum(s.attackPerSec))/秒", theme: theme)
                StatLineView(label: "攻击距离", value: "\(Int(info.base.attackRange))", theme: theme)
                // 近战英雄没有弹道
                StatLineView(label: "弹道速度", value: info.base.projectileSpeed > 0 ? "\(Int(info.base.projectileSpeed))" : "—", theme: theme)
                StatLineView(label: "移动速度", value: "\(Int(s.moveSpeed))", theme: theme)
                StatLineView(label: "转身速率", value: HeroLibrary.fmtNum(info.base.turnRate), theme: theme)
                StatLineView(label: "生命恢复", value: "\(HeroLibrary.fmtNum(s.healthRegen))/秒", theme: theme)
                StatLineView(label: "魔法恢复", value: "\(HeroLibrary.fmtNum(s.manaRegen))/秒", theme: theme)
                StatLineView(label: "视野（昼 / 夜）", value: "\(Int(info.base.dayVision)) / \(Int(info.base.nightVision))", theme: theme)
                StatLineView(label: "攻击类型", value: info.attackType, theme: theme)
            }
        }
    }

    /// 等级 1~30：两边是 − / + 按钮，中间是滑块
    private var levelRow: some View {
        HStack(spacing: 10) {
            Text("等级").font(.system(size: 12)).foregroundColor(theme.text3)
            Text("\(level)")
                .font(.system(size: 20, weight: .heavy))
                .foregroundColor(theme.text1)
                .frame(minWidth: 26)
                .monospacedDigit()
            levelButton("−") { if level > 1 { level -= 1 } }
            Slider(value: Binding(get: { Double(level) }, set: { level = Int($0.rounded()) }), in: 1...30, step: 1)
                .tint(theme.accentFill)
            levelButton("+") { if level < 30 { level += 1 } }
        }
    }

    private func levelButton(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 16, weight: .semibold))
                .foregroundColor(theme.text2)
                .frame(width: 28, height: 28)
                .background(theme.fill1)
                .clipShape(RoundedRectangle(cornerRadius: 8))
                .overlay(RoundedRectangle(cornerRadius: 8).stroke(theme.borderStrong, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }

    private func attrBar(_ label: String, value: String, fraction: CGFloat) -> some View {
        HStack(spacing: 8) {
            Text(label).font(.system(size: 12)).foregroundColor(theme.text3).frame(width: 52, alignment: .leading)
            ThinBar(fraction: fraction, color: theme.blue, theme: theme, height: 8)
            Text(value).font(.system(size: 13, weight: .bold)).foregroundColor(theme.text1).frame(width: 52, alignment: .trailing).monospacedDigit()
        }
    }

    /// 三维卡片：数值 + 每级成长；主属性高亮并标"主"
    private func attrCards(_ s: HeroStatsAtLevel) -> some View {
        HStack(spacing: 8) {
            attrCard("力量", value: s.str, gain: info.base.strGain, main: info.primaryAttr == "str")
            attrCard("敏捷", value: s.agi, gain: info.base.agiGain, main: info.primaryAttr == "agi")
            attrCard("智力", value: s.int, gain: info.base.intGain, main: info.primaryAttr == "int")
        }
    }

    private func attrCard(_ label: String, value: Double, gain: Double, main: Bool) -> some View {
        VStack(spacing: 2) {
            HStack(alignment: .firstTextBaseline, spacing: 3) {
                Text(HeroLibrary.fmtNum(value)).font(.system(size: 20, weight: .heavy)).foregroundColor(theme.text1).monospacedDigit()
                Text("+\(HeroLibrary.fmtNum(gain))").font(.system(size: 11, weight: .semibold)).foregroundColor(theme.textGreen)
            }
            Text(label).font(.system(size: 12)).foregroundColor(theme.text3)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 10)
        .padding(.horizontal, 8)
        .background(main ? theme.blueBg : theme.fill1)
        .clipShape(RoundedRectangle(cornerRadius: 10))
        .overlay(alignment: .topTrailing) {
            if main {
                Text("主")
                    .font(.system(size: 10, weight: .bold))
                    .foregroundColor(theme.blue)
                    .padding(6)
            }
        }
    }

    // MARK: - 技能

    private var abilitiesCard: some View {
        ArcoCard(theme: theme, spacing: 10) {
            CardCaption(title: "技能", aside: "先天 / 次级技能在后面", theme: theme)
            if info.abilities.isEmpty {
                Text("没有技能数据").font(.system(size: 12)).foregroundColor(theme.text3)
            } else {
                FlowLayout(spacing: 8, lineSpacing: 8) {
                    ForEach(Array(info.abilities.enumerated()), id: \.offset) { index, ability in
                        abilityIcon(ability, index: index)
                    }
                }
                AbilityDetailView(ability: selected, level: level, theme: theme)
            }
        }
    }

    /// 技能图标：选中的描主色边；先天 / 次级的小一号；右下角是 Q W E R（大招 R、先天"先天"、次级不写）
    private func abilityIcon(_ ability: HeroAbility, index: Int) -> some View {
        let active = index == min(max(0, abilityIndex), max(0, info.abilities.count - 1))
        let small = ability.innate || ability.type == "sub"
        let size: CGFloat = small ? 38 : 46
        let key: String = ability.type == "ultimate" ? "R" : (ability.innate ? "先天" : (ability.type == "sub" ? "" : (index < Self.keyOf.count ? Self.keyOf[index] : "")))
        return Button {
            abilityIndex = index
        } label: {
            ZStack(alignment: .bottomTrailing) {
                Text(String(ability.name.prefix(2)))
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(theme.text3)
                FillImage(url: ability.img)
                if !key.isEmpty {
                    Text(key)
                        .font(.system(size: 10, weight: .bold))
                        .foregroundColor(.white)
                        .shadow(color: Color.black.opacity(0.8), radius: 1, y: 1)
                        .padding(2)
                }
            }
            .frame(width: size, height: size)
            .background(theme.fill2)
            .clipShape(RoundedRectangle(cornerRadius: 10))
            .overlay(RoundedRectangle(cornerRadius: 10).stroke(active ? theme.blue : Color.clear, lineWidth: 2))
            .opacity(small ? 0.9 : 1)
            .contentShape(RoundedRectangle(cornerRadius: 10))
        }
        .buttonStyle(.plain)
    }

    // MARK: - 天赋

    /// 左右两列，中间是等级（10 / 15 / 20 / 25）
    private var talentsCard: some View {
        ArcoCard(theme: theme, spacing: 6) {
            CardCaption(title: "天赋", theme: theme)
            let talents = info.talents
            let pairs = stride(from: 0, to: talents.count, by: 2).map { start -> (HeroTalent, HeroTalent?) in
                (talents[start], start + 1 < talents.count ? talents[start + 1] : nil)
            }
            ForEach(Array(pairs.enumerated()), id: \.offset) { _, pair in
                HStack(spacing: 8) {
                    talentBox(pair.0.name)
                    Text("\(pair.0.level)")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundColor(theme.blue)
                        .frame(width: 44)
                    talentBox(pair.1?.name ?? "")
                }
            }
        }
    }

    private func talentBox(_ text: String) -> some View {
        Text(text)
            .font(.system(size: 12))
            .foregroundColor(theme.text1)
            .lineSpacing(3)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .background(theme.fill1)
            .clipShape(RoundedRectangle(cornerRadius: 10))
    }

    // MARK: - 背景故事

    private var bioCard: some View {
        ArcoCard(theme: theme, spacing: 8) {
            CardCaption(title: "背景故事", theme: theme)
            Text(info.bio)
                .font(.system(size: 13))
                .foregroundColor(theme.text2)
                .lineSpacing(6)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

extension HeroAbility {
    /// 没有技能时占位（不会画出来）
    static let empty = HeroAbility(
        key: "", name: "", img: "", type: "basic", innate: false, maxLevel: 1, descTemplate: "", descMax: "", lore: "",
        notes: [], scepter: "", shard: "", hasScepter: false, hasShard: false, values: [], special: [], cooldowns: [], mana: [],
        behavior: "", damageType: "", bkbPierce: false, dispel: ""
    )
}

/// 选中技能的详情：名字 + 类型、施法方式 / 伤害类型、按等级替换好数值的描述、各等级数值表（当前等级高亮）、
/// 冷却 / 魔耗、备注、神杖 / 魔晶升级、技能背景
private struct AbilityDetailView: View {
    let ability: HeroAbility
    let level: Int
    let theme: ArcoTheme

    /// 看技能的哪一级：不超过技能的最高级
    private var lv: Int { max(1, min(ability.maxLevel, level)) }
    private var levels: Int { max(1, ability.maxLevel) }

    private var props: [String] {
        [
            ability.behavior,
            ability.damageType.isEmpty ? "" : "\(ability.damageType)伤害",
            ability.bkbPierce ? "无视技能免疫" : "",
            ability.dispel == "yes" ? "可驱散" : (ability.dispel == "no" ? "不可驱散" : (ability.dispel == "strong" ? "仅强驱散" : ""))
        ].filter { !$0.isEmpty }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                Text(ability.name).font(.system(size: 16, weight: .bold)).foregroundColor(theme.text1)
                typeTag
            }
            if !props.isEmpty {
                Text(props.joined(separator: " · ")).font(.system(size: 12)).foregroundColor(theme.text3)
            }
            Text(HeroLibrary.resolveDescLevel(ability.descTemplate, special: ability.special, level: lv))
                .font(.system(size: 13))
                .foregroundColor(theme.text2)
                .lineSpacing(5)
                .frame(maxWidth: .infinity, alignment: .leading)
            if !ability.values.isEmpty {
                valuesTable
            }
            if !ability.cooldowns.isEmpty {
                extraLine("冷却时间：", value: ability.cooldowns.joined(separator: " / "), suffix: " 秒")
            }
            if !ability.mana.isEmpty {
                extraLine("魔法消耗：", value: ability.mana.joined(separator: " / "), suffix: "")
            }
            if !ability.notes.isEmpty {
                VStack(alignment: .leading, spacing: 3) {
                    ForEach(ability.notes.indices, id: \.self) { i in
                        HStack(alignment: .top, spacing: 6) {
                            Text("•").font(.system(size: 12)).foregroundColor(theme.text3)
                            Text(ability.notes[i])
                                .font(.system(size: 12))
                                .foregroundColor(theme.text2)
                                .lineSpacing(3)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }
                    }
                }
            }
            if !ability.scepter.isEmpty { upgradeLine("神杖升级：", ability.scepter) }
            if !ability.shard.isEmpty { upgradeLine("魔晶升级：", ability.shard) }
            if !ability.lore.isEmpty {
                Text(ability.lore).font(.system(size: 12)).italic().foregroundColor(theme.text3)
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.fill1)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    @ViewBuilder
    private var typeTag: some View {
        if ability.type == "ultimate" {
            ArcoTagView(text: "终极技能", tone: "orange", theme: theme)
        } else if ability.innate {
            ArcoTagView(text: "先天技能", tone: "green", theme: theme)
        } else if ability.type == "sub" {
            ArcoTagView(text: "次级技能", tone: "gray", theme: theme)
        }
    }

    /// 各等级数值表：第一列是名称，后面每级一列；多级技能把当前等级那一列高亮
    private var valuesTable: some View {
        VStack(alignment: .leading, spacing: 0) {
            if levels > 1 {
                HStack(spacing: 2) {
                    Text("").frame(width: 96, alignment: .leading)
                    ForEach(1...levels, id: \.self) { n in
                        Text("\(n)")
                            .font(.system(size: 12))
                            .foregroundColor(n == lv ? theme.blue : theme.text3)
                            .frame(maxWidth: .infinity)
                    }
                }
                .padding(.vertical, 4)
                RowDivider(theme: theme)
            }
            ForEach(ability.values.indices, id: \.self) { i in
                let v = ability.values[i]
                HStack(alignment: .top, spacing: 2) {
                    Text(v.header)
                        .font(.system(size: 12))
                        .foregroundColor(theme.text1)
                        .frame(width: 96, alignment: .leading)
                        .lineLimit(2)
                    ForEach(v.values.indices, id: \.self) { j in
                        let current = j == lv - 1 && levels > 1
                        Text(v.values[j])
                            .font(.system(size: 12, weight: current ? .bold : .regular))
                            .foregroundColor(current ? theme.blue : theme.text2)
                            .frame(maxWidth: .infinity)
                            .lineLimit(1)
                            .padding(.top, 1)
                    }
                    // 这一项的数值比等级数少时补空格，各列才对齐
                    if v.values.count < levels {
                        ForEach(v.values.count..<levels, id: \.self) { _ in
                            Color.clear.frame(maxWidth: .infinity)
                        }
                    }
                }
                .padding(.vertical, 4)
                RowDivider(theme: theme)
            }
        }
    }

    private func extraLine(_ label: String, value: String, suffix: String) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 2) {
            Text(label).font(.system(size: 12)).foregroundColor(theme.text2)
            Text(value).font(.system(size: 12, weight: .bold)).foregroundColor(theme.goldText)
            if !suffix.isEmpty {
                Text(suffix).font(.system(size: 12)).foregroundColor(theme.text2)
            }
        }
    }

    private func upgradeLine(_ label: String, _ text: String) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 2) {
            Text(label).font(.system(size: 12, weight: .bold)).foregroundColor(theme.goldText)
            Text(text)
                .font(.system(size: 12))
                .foregroundColor(theme.text2)
                .lineSpacing(3)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}
