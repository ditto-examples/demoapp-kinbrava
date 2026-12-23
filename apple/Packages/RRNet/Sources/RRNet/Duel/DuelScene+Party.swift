import SpriteKit
import SwiftUI

// The duel's party area (plan 2026-12-04 Task 9): who is in it and how its cards stack. Split out of DuelScene.swift.
extension DuelScene {
    // MARK: Party

    /// One party card as the scene draws it (`ArenaPartyMember`).
    struct Member {
        var look: MemberCardNode.Look
        var slot: Int
        var hp: Int
        var maxHp: Int
        var power: Double?
        var dimmed = false
    }

    /// Your party: your teammates above you (2v2), me last. Watching: side A's hero(es). As `ArenaDuelView.members`.
    func partyMembers() -> [Member] {
        let m = model
        if let teams = teamsNow {
            return teams.party.map { h in
                var chips = ArenaChip.statuses(weakness: h.weakness, glowing: h.glowing, shielded: h.shielded, reflecting: h.reflecting,
                                               poisoned: h.poisoned, marked: h.marked, knockedOut: h.knockedOut, effects: h.effects)
                if h.guarded { chips.append(ArenaChip(text: teams.guardedChip, color: Palette.gold)) }
                let look = MemberCardNode.Look(name: h.name, portraitID: h.portraitID, classID: h.classID, isMe: h.isMe,
                                               watched: m.spectating, showsPower: h.hasPower, chips: chips)
                return Member(look: look, slot: h.slot, hp: h.hp, maxHp: h.maxHp,
                              power: h.isMe ? Double(refillingPower() ?? m.me?.powerMilli ?? 0) / 1000 : nil, dimmed: h.knockedOut)
            }
        }
        guard let me = m.me else { return [] }
        let team = m.teammates.enumerated().map { i, t in
            Member(look: MemberCardNode.Look(name: t.name, portraitID: t.portraitID, classID: t.classID, isMe: false, watched: false,
                                             showsPower: true, chips: []),
                   slot: m.opponentSlot + max(1, m.otherOpponents.count + 1) + i, hp: t.hp, maxHp: t.maxHp,
                   power: Double(t.powerMilli) / 1000)
        }
        let chips = ArenaChip.statuses(weakness: me.weakness, glowing: me.glowing, shielded: me.shielded, reflecting: me.reflecting,
                                       poisoned: me.poisoned, marked: me.marked, effects: me.effects)
        let look = m.partyLook
        let mine = MemberCardNode.Look(name: look?.name ?? m.playerName ?? "", portraitID: look?.portraitID ?? table.portraitID,
                                       classID: look?.classID ?? table.classID, isMe: true, watched: look != nil, showsPower: true,
                                       chips: chips)
        return team + [Member(look: mine, slot: m.mySlot, hp: me.hp, maxHp: me.maxHp,
                              power: Double(refillingPower() ?? me.powerMilli) / 1000)]
    }

    /// A host-run match refills my gauge between its States (`DuelModel.powerMilliNow`); nil for the Arena, while watching,
    /// and outside the live duel.
    func refillingPower() -> Int? {
        guard model.isLive, !model.spectating else { return nil }
        return model.powerMilliNow()
    }

    /// The party area: the arena zoomed from below under its shade, the team's name (2v2), and the cards stacked at the
    /// bottom; in a window too short for every card the teammates above you go first (`ViewThatFits` in SwiftUI).
    func buildParty(_ g: Geometry) {
        partyLayer.removeAllChildren()
        memberNodes = []
        for slot in heroFrames.keys where !opponentNodes.contains(where: { $0.slot == slot }) { heroFrames[slot] = nil }
        let m = model
        let art = BackdropNode(wing: m.stage.wing, size: CGSize(width: g.column, height: g.partyH), zoom: CGFloat(ArenaLayout.zoom),
                               shade: CGFloat(ArenaLayout.shade))
        partyLayer.addOrdered(art)
        if let caption = teamsNow?.partyTeam {
            let size = 11 * fightTextScale
            let label = ArtLabel(.bold, size, DuelColors.gold)
            label.fit(caption, size: size, maxWidth: g.column - 20, minScale: 0.6, weight: .bold)
            label.position = CGPoint(x: 10, y: -(4 + DuelType.lineHeight(size, .bold) / 2))
            label.zPosition = 10
            partyLayer.addOrdered(label)
        }
        let all = partyMembers()
        let pad: CGFloat = 6, gap: CGFloat = 6
        let width = g.column - 2 * pad
        let large = g.large
        var chosen: (members: [Member], heights: [CGFloat], roomy: Bool, chipsLine: Bool) = ([], [], false, false)
        for drop in 0..<max(1, all.count) {
            let list = Array(all.dropFirst(drop))
            let n = CGFloat(max(1, list.count))
            let share = (g.partyH - pad * 2 - gap * (n - 1)) / n
            let roomy = share >= (large ? 71 + 54 * fightTextScale : 57 + 50 * fightTextScale)
            let chipsLine = share >= (large ? 74 + 72 * fightTextScale : 60 + 66 * fightTextScale)
            let heights = list.map { MemberCardNode.height($0.look, roomy: roomy, chipsLine: chipsLine, large: large, scale: fightTextScale) }
            chosen = (list, heights, roomy, chipsLine)
            if heights.reduce(0, +) + gap * (n - 1) + 2 * pad <= g.partyH { break }
        }
        let total = chosen.heights.reduce(0, +) + gap * CGFloat(max(0, chosen.members.count - 1))
        // Even one card may not fit (a phone on its side at the largest text): first give up the vertical padding (down to
        // 1 pt), and only then let the card be cut at the bottom; it never draws above the area over the hand.
        let vpad = total + 2 * pad <= g.partyH ? pad : min(pad, max(1, (g.partyH - total) / 2))
        var y = max(0, g.partyH - vpad - total)
        for (member, _) in zip(chosen.members, chosen.heights) {
            let card = MemberCardNode(member.look, slot: member.slot, width: width, roomy: chosen.roomy, chipsLine: chosen.chipsLine,
                                      large: large, scale: fightTextScale, catalog: m.catalogCards)
            card.name = "member.\(member.slot)"
            card.position = CGPoint(x: pad, y: -y)
            card.zPosition = 2
            partyLayer.addOrdered(card)
            memberNodes.append(card)
            heroFrames[member.slot] = CGRect(x: g.x0 + pad, y: -(g.partyTop + y + card.height), width: width, height: card.height)
            y += card.height + gap
        }
    }
}
