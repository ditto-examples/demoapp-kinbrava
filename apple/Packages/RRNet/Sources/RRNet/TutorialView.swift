import SwiftUI

/// Measure at the final column width so wrapped text and larger fonts set the
/// height for every card in the row. A single column keeps its natural heights.
struct TutorialCardGrid: Layout {
    var columns: Int? = nil
    var minimumWidth: CGFloat = 340
    var spacing: CGFloat = 12
    var rowSpacing: CGFloat = 10

    private func frames(width: CGFloat, subviews: Subviews) -> [CGRect] {
        let count = columns ?? max(1, Int((width + spacing) / (minimumWidth + spacing)))
        let cardWidth = max(0, (width - CGFloat(count - 1) * spacing) / CGFloat(count))
        let proposal = ProposedViewSize(width: cardWidth, height: nil)
        var frames: [CGRect] = []
        var y: CGFloat = 0
        for start in stride(from: 0, to: subviews.count, by: count) {
            let row = subviews[start..<min(start + count, subviews.count)]
            let height = row.map { $0.sizeThatFits(proposal).height }.max() ?? 0
            for column in 0..<row.count {
                frames.append(CGRect(x: CGFloat(column) * (cardWidth + spacing), y: y, width: cardWidth, height: height))
            }
            y += height + rowSpacing
        }
        return frames
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? minimumWidth
        return CGSize(width: width, height: frames(width: width, subviews: subviews).last?.maxY ?? 0)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for (view, frame) in zip(subviews, frames(width: bounds.width, subviews: subviews)) {
            view.place(at: CGPoint(x: bounds.minX + frame.minX, y: bounds.minY + frame.minY),
                       anchor: .topLeading, proposal: ProposedViewSize(frame.size))
        }
    }
}

/// Player lessons fill the current presentation, including when opened from the server guide.
struct TutorialView: View {
    @Environment(\.dynamicTypeSize) private var textSize
    private let onClose: () -> Void
    @State private var page: RuleValue
    private let server: Bool

    init(server: Bool = false, onClose: @escaping () -> Void) {
        self.onClose = onClose
        self.server = server
        _page = State(initialValue: Self.load(server ? "server/player" : ""))
    }

    private var backRoute: String? {
        if let route = page.backRoute.string { return route }
        if page.backToTutorial.flag || server { return server ? "server/player" : "" }
        return nil
    }

    private func goBack() {
        if let backRoute, backRoute != "server" { page = Self.load(backRoute) }
        else { onClose() }
    }

    private static func load(_ route: String) -> RuleValue {
        NativeGame.query("tutorial", ["balance": NativeGame.base.raw, "route": route])
    }

    var body: some View {
        VStack(spacing: 10) {
            HStack {
                BackButton(place: backRoute == nil ? .menu : .tutorial, escape: true, action: goBack)
                    .padding(.horizontal, 12)
                    .background { FramePanel("button_frame", pixelScale: 0.32) }
                Spacer()
                Text(page.title.text).font(.px(.title2, .bold)).foregroundStyle(Palette.gold)
            }
            .clearsWindowControls()
            if inPractice { practice } else { guide }
        }
        .padding(inPractice ? 10 : 16)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background {
            if inPractice { FightBackground() }
            else { RoomBackdropView(wing: "training_hall").overlay(.black.opacity(0.45)).ignoresSafeArea() }
        }
        .foregroundStyle(Palette.text)
        .accessibilityAction(.escape, goBack)
    }

    private var guide: some View {
        let rows = page.rows.list
        // Class choices and mode tabs precede the deck. Keep each set of controls
        // together so the first card never lands beside the class or mode picker.
        let controls = rows.prefix { $0.list.count > 1 }
        return ScrollView {
            VStack(spacing: 10) {
                Text(page.prompt.text)
                    .font(.px(.body)).multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 20).padding(.vertical, 14).frame(maxWidth: .infinity)
                    .background { FramePanel("message_frame", pixelScale: 0.38) }
                if let modes = controls.last {
                    let classes = controls.dropLast().flatMap(\.list)
                    TutorialCardGrid(minimumWidth: 130, spacing: 8, rowSpacing: 8) {
                        ForEach(classes, id: \.action.text) { item in
                            option(item, columns: 2)
                        }
                    }
                    HStack(spacing: 8) {
                        ForEach(modes.list, id: \.action.text) { item in
                            option(item, columns: modes.list.count)
                        }
                    }
                }
                TutorialCardGrid(minimumWidth: textSize.isAccessibilitySize ? 540 : 340, rowSpacing: 12) {
                    ForEach(rows.dropFirst(controls.count).flatMap(\.list), id: \.art.text) { item in
                        if item.effects.optional != nil {
                            guideCard(item)
                        } else {
                            option(item, columns: 1)
                        }
                    }
                }
            }
        }
        .id(page.title.text)
    }

    private func option(_ item: RuleValue, columns: Int) -> some View {
        Button { choose(item) } label: { tile(item, columns: columns) }
            .buttonStyle(.plain)
            .accessibilityAddTraits(item.focus.flag ? .isSelected : [])
    }

    private var inPractice: Bool { page.fight.optional != nil }
    @GestureState private var drag: Drag?
    @State private var boxes: [String: CGRect] = [:]

    private struct Drag {
        let id: UInt32
        let delta: CGSize
        let point: CGPoint
        let card: RuleValue
    }

    private func choose(_ item: RuleValue) {
        SoundPlayer.shared.cue("ui.tap")
        page = Self.load(item.action.text)
    }

    private func practiceButton(_ item: RuleValue) -> some View {
        Button { choose(item) } label: {
            HStack(spacing: 5) {
                picture(item.art.text, size: 24)
                Text(item.label.text).font(.px(.callout, .bold)).lineLimit(1).minimumScaleFactor(0.6)
                    .foregroundStyle(item.focus.flag ? Palette.background : Palette.gold)
            }.padding(.horizontal, 10).frame(maxWidth: .infinity, minHeight: 42)
                .background { FramePanel(item.frame.text, pixelScale: 0.29) }
                .contentShape(Rectangle())
        }.buttonStyle(.plain)
    }

    private var powerName: String {
        page.fight.powerName.string ?? (page.fight.ally.optional == nil ? "Action" : "Holy Light")
    }

    private func dropRoute(_ item: RuleValue, _ key: String) -> String? {
        item.drops[key].string ?? (page.fight.target.text == key ? item.drop.string : nil)
    }

    private func targetRing(_ key: String, _ item: RuleValue) -> some View {
        let active = page.fight.target.text == key || item.focus.flag
        let over = drag.map { dropRoute($0.card, key) != nil && boxes[key]?.contains($0.point) == true } ?? false
        return Rectangle().strokeBorder(over ? Palette.ok : Palette.gold, lineWidth: over ? 4 : 2)
            .opacity(active || over ? 1 : 0).allowsHitTesting(false)
    }

    private func enemy(_ item: RuleValue, key: String) -> some View {
        let dual = page.fight.other.optional != nil
        let duel = page.fight.arena.flag
        let accent: Color = page.fight.ice.flag ? .cyan : page.fight.fire.flag ? .orange : Palette.muted
        let labels = dual ? AnyLayout(VStackLayout(spacing: 2)) : AnyLayout(HStackLayout())
        return Button { choose(item) } label: {
            GeometryReader { area in
                ZStack(alignment: .bottom) {
                    let size = min(area.size.width, max(1, area.size.height - (dual ? 62 : 46)))
                    picture(item.art.text, size: duel ? size * 0.8 : size)
                        .overlay { if duel { Rectangle().stroke(accent, lineWidth: 3) } }
                        .shadow(color: duel ? accent : page.fight.fire.flag ? .red : .black, radius: 6)
                        .padding(.bottom, duel ? 6 + size * 0.1 : 6)
                        .opacity(item.meter.int == 0 ? 0.2 : 1)
                    VStack(spacing: 3) {
                        labels {
                            Text(item.label.text)
                            if !dual { Spacer() }
                            Text(item.detail.text).foregroundStyle(duel ? accent : page.fight.fire.flag || dual ? .orange : Palette.text)
                        }.font(.px(.callout, .bold)).lineLimit(1).minimumScaleFactor(0.5)
                        ProgressView(value: Double(item.meter.int), total: 100).tint(Palette.blood)
                    }.padding(7).background(.black.opacity(0.76)).frame(maxHeight: .infinity, alignment: .top)
                }
            }.contentShape(Rectangle())
        }.buttonStyle(.plain)
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .named("practice")) } action: { boxes[key] = $0 }
            .overlay { targetRing(key, item) }
    }

    private func teammate(_ item: RuleValue) -> some View {
        Button { choose(item) } label: {
            HStack(spacing: 6) {
                picture(item.art.text, size: 27)
                VStack(spacing: 2) {
                    Text(item.label.text).foregroundStyle(Palette.gold)
                    Text(item.detail.text)
                    ProgressView(value: Double(item.meter.int), total: 100).tint(Palette.ok)
                }.font(.px(.caption, .bold)).lineLimit(1).minimumScaleFactor(0.6)
            }.padding(.horizontal, 12).padding(.vertical, 8).frame(maxWidth: .infinity)
                .background { FramePanel("hero_card_frame", pixelScale: 0.26) }
                .contentShape(Rectangle())
        }.buttonStyle(.plain)
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .named("practice")) } action: { boxes["ally"] = $0 }
            .overlay { targetRing("ally", item) }
    }

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var phase
    @State private var celebrated = false

    private func celebration(_ award: RuleValue) -> some View {
        GeometryReader { area in
            ZStack {
                Color.black.opacity(0.65)
                if !reduceMotion && !award.lost.flag {
                    ForEach(0..<36, id: \.self) { i in
                        Rectangle().fill(i.isMultiple(of: 2) ? Palette.gold : Palette.ok)
                            .frame(width: 5, height: 9)
                            .rotationEffect(.degrees(celebrated ? 360 : 0))
                            .position(x: area.size.width * CGFloat((i * 23) % 37) / 37,
                                      y: celebrated ? area.size.height + 10 : -10)
                            .animation(.linear(duration: 1.5).delay(Double(i % 10) * 0.08), value: celebrated)
                    }
                }
                VStack(spacing: 4) {
                    if area.size.height > 110 {
                        picture(award.art.text, size: min(80, area.size.height - 86))
                            .scaleEffect(celebrated || reduceMotion ? 1 : 0.1)
                            .animation(.spring(duration: 0.55, bounce: 0.45), value: celebrated)
                    }
                    Text(award.detail.text).font(.px(.title2, .bold)).foregroundStyle(Palette.gold)
                        .lineLimit(1).minimumScaleFactor(0.6)
                    practiceButton(award).frame(maxWidth: 265)
                }.padding(.horizontal, 10)
            }
            .onAppear {
                SoundPlayer.shared.cue(award.lost.flag ? "sting.defeat" : "sting.victory")
                celebrated = true
            }.onDisappear { celebrated = false }
        }
    }

    private func battlefield(_ rows: [RuleValue]) -> some View {
        ZStack {
            if let award = page.award.optional {
                celebration(award)
            } else {
                HStack(spacing: 1) {
                    enemy(rows[0].list[0], key: "enemy")
                    if let other = page.fight.other.optional { enemy(other, key: "other") }
                }
            }
        }
        .background { RoomBackdropView(wing: page.fight.wing.string ?? "training_hall") }
        .clipped()
    }

    private func hero(_ item: RuleValue) -> some View {
        let fight = page.fight
        return Button { choose(item) } label: {
            HStack(spacing: 8) {
                picture(item.art.text, size: 38)
                VStack(alignment: .leading, spacing: 2) {
                    Text(item.label.text).font(.px(.caption, .bold)).foregroundStyle(Palette.gold)
                    HPBarView(hp: fight.hp.int, maxHp: fight.maxHp.int, downMs: 0, compact: true)
                    PowerBarView(value: Double(fight.power.int), max: fight.cap.int, name: powerName, color: fight.arena.flag ? .blue : .orange, compact: true)
                }
            }.padding(.horizontal, 13).padding(.vertical, 9)
                .background { FramePanel("you_card_frame", pixelScale: 0.28) }
                .contentShape(Rectangle())
        }.buttonStyle(.plain)
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .named("practice")) } action: { boxes["you"] = $0 }
            .overlay { targetRing("you", item) }
    }

    private func practiceHand(_ row: RuleValue, height: CGFloat) -> some View {
        HStack(spacing: 5) {
            ForEach(Array(row.list.enumerated()), id: \.offset) { _, item in
                if let card = SharedGame.catalog.card(item.wireId.uint) {
                    let held = drag?.id == card.wireID
                    let ready = item.drop.string != nil || item.focus.flag
                    PlayingCard(card: card, affordable: card.cost <= page.fight.power.int,
                                lifted: held, glowMatch: ready && page.fight.fire.flag,
                                comboHint: false, minHeight: height, maxHeight: height,
                                arena: page.fight.arena.flag, rulesOverride: item.summary.string)
                        .overlay { if ready && !held { Rectangle().stroke(Palette.gold, lineWidth: 2).shadow(color: Palette.gold, radius: 5) } }
                        .contentShape(Rectangle())
                        .offset(held ? drag?.delta ?? .zero : .zero)
                        .zIndex(held ? 1 : 0)
                        .gesture(DragGesture(minimumDistance: 7, coordinateSpace: .named("practice"))
                            .updating($drag) { value, state, _ in
                                if state == nil { SoundPlayer.shared.cue("ui.card.drag") }
                                state = Drag(id: card.wireID, delta: value.translation, point: value.location, card: item)
                            }.onEnded { value in
                                // Arena keeps running during a drag. Use the current hand,
                                // including power earned and damage taken since pickup.
                                guard page.award.optional == nil,
                                      let current = page.rows.list.dropLast(2).last?.list.first(where: { $0.wireId.uint == card.wireID }) else { return }
                                let next = boxes.compactMap { key, box in
                                    box.contains(value.location) ? dropRoute(current, key) : nil
                                }.first
                                SoundPlayer.shared.cue(next == nil ? "ui.card.return" : "ui.card.cast")
                                page = Self.load(next ?? page.fight.miss.text)
                            })
                        .onTapGesture { choose(item) }
                        .accessibilityElement(children: .ignore)
                        .accessibilityLabel("\(card.name), \(card.cost) \(powerName). \(item.summary.string ?? card.summary)")
                        .accessibilityAddTraits(.isButton)
                        .accessibilityAction { choose(item) }
                }
            }
        }.frame(maxWidth: .infinity).zIndex(2)
    }

    private var practice: some View {
        let rows = page.rows.list
        return GeometryReader { area in
            let wide = area.size.width > area.size.height && area.size.width > 490
            let short = area.size.height < 410
            let layout = wide ? AnyLayout(HStackLayout(spacing: 10)) : AnyLayout(VStackLayout(spacing: 10))
            layout {
                VStack(spacing: 8) {
                    Text(page.prompt.text).font(.px(.body, .bold))
                        .lineLimit(4).minimumScaleFactor(0.65).multilineTextAlignment(.center)
                        .padding(.horizontal, 15).padding(.vertical, 10).frame(maxWidth: .infinity)
                        .frame(height: short ? 79 : 96)
                        .background { FramePanel("message_frame", pixelScale: 0.31) }
                        .layoutPriority(1)
                    battlefield(rows)
                    if page.fight.ally.optional != nil || rows.count == 5 {
                        HStack(spacing: 5) {
                            if let ally = page.fight.ally.optional { teammate(ally).disabled(page.award.optional != nil) }
                            if rows.count == 5 { practiceButton(rows[1].list[0]) }
                        }
                    }
                }
                VStack(spacing: short ? 5 : 10) {
                    practiceHand(rows[rows.count - 3], height: min(184, max(86, area.size.height * (wide ? 0.43 : 0.24))))
                        .disabled(page.award.optional != nil)
                    hero(rows[rows.count - 2].list[0]).disabled(page.award.optional != nil)
                    HStack(spacing: 6) {
                        practiceButton(rows.last!.list[0])
                        practiceButton(rows.last!.list[1])
                    }
                }.frame(maxWidth: .infinity).zIndex(1)
            }
        }.coordinateSpace(name: "practice")
        .task {
            while !Task.isCancelled {
                let ms = page.tickMs.optional == nil ? 1000 : page.tickMs.int
                do { try await Task.sleep(for: .milliseconds(ms)) } catch { return }
                if phase == .active, let tick = page.tick.string, drag == nil || page.tickMs.optional != nil {
                    page = Self.load(tick)
                }
            }
        }
    }

    private func artwork(_ key: String) -> CGImage? {
        if key.hasPrefix("portrait_") { return Portraits.cgImage(Int(key.dropFirst(9)) ?? 0) }
        if key.hasPrefix("monster_") { return MonsterArt.cgImage(wireID: UInt32(key.dropFirst(8)) ?? 0) }
        if key.hasPrefix("card_") { return CardArt.cgImage(cardID: String(key.dropFirst(5))) }
        return UIArt.icon(key)
    }

    @ViewBuilder private func picture(_ key: String, size: CGFloat) -> some View {
        if let image = artwork(key) {
            Image(decorative: image, scale: 1)
                .interpolation(.none).resizable().scaledToFit().frame(width: size, height: size)
        }
    }

    private func guideCard(_ item: RuleValue) -> some View {
        VStack(alignment: .leading, spacing: 7) {
            HStack(spacing: 12) {
                picture(item.art.text, size: 60)
                VStack(alignment: .leading, spacing: 4) {
                    Text(item.label.text).font(.px(.title3, .bold)).foregroundStyle(Palette.gold)
                    Text(item.detail.text).font(.px(.body))
                }
            }
            ForEach(Array(item.effects.list.enumerated()), id: \.offset) { _, effect in
                HStack(spacing: 8) {
                    picture(effect.icon.text, size: 24)
                    Text(effect["text"].text).font(.px(.body, .bold))
                }
            }
            Rectangle().fill(Palette.text.opacity(0.25)).frame(height: 1)
            HStack(spacing: 10) {
                ForEach(Array(item.modes.list.enumerated()), id: \.offset) { _, mode in
                    HStack(spacing: 4) {
                        picture(mode.icon.text, size: 19)
                        Text(mode["text"].text).font(.px(.footnote, .bold)).lineLimit(1).minimumScaleFactor(0.7)
                    }
                }
            }
        }
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .padding(17)
        .background { FramePanel(item.frame.text, pixelScale: 0.4) }
        .accessibilityElement(children: .combine)
    }

    private func tile(_ item: RuleValue, columns: Int) -> some View {
        let target = item.focus.flag
        let monster = item.art.text.hasPrefix("monster_")
        let hand = columns == 4
        let card = item.art.text.hasPrefix("card_")
        let size: CGFloat = monster ? 72 : columns == 2 ? 30 : columns == 3 ? 32 : hand ? 46 : 50
        let layout = columns >= 3 ? AnyLayout(VStackLayout(spacing: 3)) : AnyLayout(HStackLayout(spacing: 6))
        return layout {
            picture(item.art.text, size: size)
            VStack(spacing: 3) {
                Text(item.label.text).font(.px(columns >= 3 ? .callout : .headline, .bold))
                    .foregroundStyle(target ? Palette.background : Palette.gold)
                    .lineLimit(columns == 3 ? 1 : 2).minimumScaleFactor(0.65).multilineTextAlignment(.center)
                    .frame(minHeight: hand ? 38 : nil)
                if !item.detail.text.isEmpty {
                    Text(item.detail.text).font(.px(hand ? .headline : .callout, hand ? .bold : .regular))
                        .foregroundStyle(target ? Palette.background : Palette.text)
                        .multilineTextAlignment(.center)
                }
                if item.meter.int >= 0 {
                    ProgressView(value: Double(item.meter.int), total: 100)
                        .tint(monster ? Palette.blood : target ? Palette.background : Palette.gold)
                }
            }.frame(maxWidth: .infinity)
        }
        .padding(.horizontal, hand ? 8 : columns == 1 ? 16 : 12)
        .padding(.vertical, hand ? 12 : 10)
        .frame(maxWidth: .infinity, minHeight: columns == 3 ? 82 : 52, maxHeight: .infinity)
        .background { FramePanel(item.frame.text, pixelScale: card || columns > 1 ? 0.31 : 0.38) }
        .contentShape(Rectangle())
    }
}
