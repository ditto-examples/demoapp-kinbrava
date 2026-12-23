import SwiftUI

/// Ink and parchment colors for the spellbook pages.
enum Ink {
    static let text = Color(red: 0.23, green: 0.15, blue: 0.09)
    static let faded = Color(red: 0.42, green: 0.31, blue: 0.20)
    static let red = Color(red: 0.62, green: 0.13, blue: 0.10)
    static let gold = Color(red: 0.72, green: 0.52, blue: 0.12)
}

/// A pixel-art button (PixelLab `button_frame`, 9-slice) with a Kinbrava Pixel label.
public struct PixelButton: View {
    let title: String
    var icon: String?
    var compact = false
    /// Label color (gold by default; red for destructive buttons).
    var tint: Color?
    let action: () -> Void
    @Environment(\.isEnabled) private var isEnabled

    public init(_ title: String, icon: String? = nil, compact: Bool = false, tint: Color? = nil, action: @escaping () -> Void) {
        self.title = title; self.icon = icon; self.compact = compact; self.tint = tint; self.action = action
    }

    public var body: some View {
        Button(action: Tap.sound(action)) {
            HStack(spacing: 8) {
                if let icon { Image(systemName: icon).font(.px(size: compact ? 14 : 18, .bold)) }
                Text(title).font(.px(size: compact ? 15 : 19, .bold)).lineLimit(1).minimumScaleFactor(0.7)
            }
            .foregroundStyle(isEnabled ? (tint ?? Palette.gold) : Palette.muted)
            .padding(.horizontal, compact ? 22 : 30)
            .padding(.vertical, compact ? 14 : 20)
            .frame(maxWidth: compact ? nil : .infinity)
            .background { FramePanel("button_frame", pixelScale: compact ? 0.35 : 0.45) }
            .opacity(isEnabled ? 1 : 0.55)
        }
        .buttonStyle(PressedScale())
    }
}

private struct PressedScale: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.scaleEffect(configuration.isPressed ? 0.96 : 1).animation(.easeOut(duration: 0.08), value: configuration.isPressed)
    }
}

/// Class emblem (PixelLab `class_<id>` icon), with an SF Symbol fallback.
struct ClassEmblem: View {
    let classID: String
    let size: CGFloat

    var body: some View {
        if let cg = UIArt.icon("class_\(classID)") {
            Image(decorative: cg, scale: 1).resizable().interpolation(.none).scaledToFit().frame(width: size, height: size)
        } else {
            Image(systemName: ClassIcon.symbol(classID)).font(.system(size: size * 0.6)).frame(width: size, height: size)
        }
    }
}

// MARK: Main screen: your heroes

/// "YOUR HEROES": one card per saved hero (tap to play as them), plus a new-hero card.
public struct HeroShelf: View {
    let roster: CharacterRoster
    let catalog: RaidCatalog?
    let onCreate: () -> Void
    let onEdit: (HeroCharacter) -> Void

    public var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if roster.characters.isEmpty {
                Text("Every adventure starts with a hero.").font(.px(.callout)).foregroundStyle(Palette.muted)
                PixelButton("CREATE YOUR HERO", icon: "sparkles", action: onCreate)
            } else {
                HStack {
                    Text("YOUR HEROES").font(.px(.caption, .bold)).foregroundStyle(Palette.muted)
                    Spacer()
                    if let hero = roster.selected {
                        Button("Edit \(hero.name)") { onEdit(hero) }.font(.px(.caption, .bold)).foregroundStyle(Palette.gold)
                    }
                }
                ScrollViewReader { proxy in
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 10) {
                            ForEach(roster.characters) { hero in
                                HeroTile(hero: hero, className: catalog?.heroClass(hero.classID)?.name ?? hero.classID.capitalized,
                                         selected: hero.id == roster.selectedID)
                                    .id(hero.id)
                                    .onTapGesture { withAnimation(.easeOut(duration: 0.15)) { roster.select(hero.id) } }
                                    .onLongPressGesture { onEdit(hero) }
                            }
                            NewHeroTile().onTapGesture(perform: onCreate)
                        }
                        .padding(.vertical, 4)
                    }
                    .onAppear { if let id = roster.selectedID { proxy.scrollTo(id, anchor: .center) } }
                }
            }
        }
    }
}

/// A saved hero as a framed character card.
struct HeroTile: View {
    let hero: HeroCharacter
    let className: String
    let selected: Bool

    var body: some View {
        VStack(spacing: 4) {
            PortraitBadge(id: hero.portraitID, size: 64)
            Text(hero.name).font(.px(size: 15, .bold)).foregroundStyle(selected ? Palette.gold : Palette.text)
                .lineLimit(1).minimumScaleFactor(0.7)
            HStack(spacing: 3) {
                ClassEmblem(classID: hero.classID, size: 18)
                Text(className).font(.px(.caption2, .semibold)).foregroundStyle(Palette.muted)
            }
        }
        .padding(.horizontal, 24)
        .padding(.top, 24)
        .padding(.bottom, 26)
        .frame(width: 136)
        .background(FramePanel("hero_card_frame"))
        .overlay(alignment: .top) {
            if selected {
                Text("PLAYING").font(.px(size: 10, .bold)).foregroundStyle(Palette.background)
                    .padding(.horizontal, 8).padding(.vertical, 2)
                    .background(Palette.gold, in: Capsule())
                    .offset(y: -6)
            }
        }
        .shadow(color: selected ? Palette.gold.opacity(0.6) : .clear, radius: 8)
        .opacity(selected ? 1 : 0.8)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(hero.name), \(className)\(selected ? ", playing" : "")")
        .accessibilityHint("Tap to play as this hero. Touch and hold to edit.")
        .accessibilityAddTraits(selected ? [.isButton, .isSelected] : .isButton)
    }
}

struct NewHeroTile: View {
    var body: some View {
        VStack(spacing: 8) {
            Image(systemName: "plus").font(.px(size: 28, .bold))
            Text("NEW\nHERO").font(.px(size: 14, .bold)).multilineTextAlignment(.center)
        }
        .foregroundStyle(Palette.gold)
        .frame(width: 104, height: 150)
        .background(RoundedRectangle(cornerRadius: 10).strokeBorder(Palette.gold.opacity(0.6), style: StrokeStyle(lineWidth: 2, dash: [6, 5])))
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
        .accessibilityLabel("Create a new hero")
        .accessibilityAddTraits(.isButton)
    }
}

// MARK: The spellbook (create / edit a hero)

/// Create or edit a hero on a spellbook page: name in ink, class emblems, portrait gallery. Left with the standard back
/// button above the book (2026-12-17, as the Cocos player): "‹ LOBBY", or "‹ MENU" after CLEAR PLAYERS.
public struct SpellbookView: View {
    let roster: CharacterRoster
    let catalog: RaidCatalog?
    let editing: HeroCharacter?
    /// Where the back button returns to.
    let back: BackPlace
    let onClose: () -> Void

    @State private var name: String
    @State private var classID: String
    @State private var portraitID: Int
    @State private var tried = false
    @FocusState private var nameFocused: Bool

    public init(roster: CharacterRoster, catalog: RaidCatalog?, editing: HeroCharacter?, back: BackPlace = .lobby,
                onClose: @escaping () -> Void) {
        self.roster = roster; self.catalog = catalog; self.editing = editing; self.back = back; self.onClose = onClose
        _name = State(initialValue: editing?.name ?? "")
        _classID = State(initialValue: editing?.classID ?? "warrior")
        _portraitID = State(initialValue: editing?.portraitID ?? (Portraits.ids.randomElement() ?? 1))
    }

    private var problem: String? { roster.nameProblem(name) }

    public var body: some View {
        ZStack {
            Color(red: 0.16, green: 0.09, blue: 0.06).ignoresSafeArea() // the book's leather
            VStack(spacing: 0) {
            // The back button above the book, top left; it never scrolls away.
            HStack {
                backButton
                Spacer(minLength: 0)
            }
            .clearsWindowControls()
            .padding(.horizontal, 16).padding(.top, 4)
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text(editing == nil ? "A NEW HERO" : "THE BOOK OF \(editing!.name.uppercased())")
                        .font(.px(size: 24, .bold)).foregroundStyle(Ink.text)
                        .frame(maxWidth: .infinity)
                    Text("Write your name, choose your calling, and show your face.")
                        .font(.px(.footnote)).foregroundStyle(Ink.faded).multilineTextAlignment(.center)
                        .frame(maxWidth: .infinity)

                    inkLabel("NAME")
                    VStack(alignment: .leading, spacing: 2) {
                        TextField("", text: $name, prompt: Text("your hero's name").foregroundStyle(Ink.faded.opacity(0.6)))
                            .font(.px(size: 26, .bold))
                            .foregroundStyle(Ink.text)
                            .tint(Ink.red)
                            .autocorrectionDisabled()
                            .focused($nameFocused)
                            .submitLabel(.done)
                            .onChange(of: name) { _, new in
                                let cleaned = roster.cleanName(new)
                                if cleaned != new { name = cleaned }
                            }
                        Rectangle().fill(Ink.text.opacity(0.7)).frame(height: 2)
                        if tried, let problem {
                            Text(problem).font(.px(.caption, .bold)).foregroundStyle(Ink.red)
                        } else {
                            Text("Up to 12 letters. Everyone at the table sees it.").font(.px(.caption2)).foregroundStyle(Ink.faded)
                        }
                    }

                    inkLabel("CALLING")
                    LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
                        ForEach(catalog?.classes ?? []) { cls in
                            Button { classID = cls.id } label: {
                                HStack(spacing: 8) {
                                    ClassEmblem(classID: cls.id, size: 44)
                                    VStack(alignment: .leading, spacing: 0) {
                                        Text(cls.name).font(.px(size: 17, .bold)).foregroundStyle(Ink.text)
                                        Text(cls.role).font(.px(.caption)).foregroundStyle(Ink.faded)
                                    }
                                    Spacer(minLength: 0)
                                }
                                .padding(8)
                                .background(RoundedRectangle(cornerRadius: 8).fill(classID == cls.id ? Ink.gold.opacity(0.25) : .clear))
                                .overlay(RoundedRectangle(cornerRadius: 8).stroke(classID == cls.id ? Ink.gold : Ink.faded.opacity(0.35),
                                                                                    lineWidth: classID == cls.id ? 3 : 1))
                            }
                            .buttonStyle(.plain)
                            .accessibilityAddTraits(classID == cls.id ? .isSelected : [])
                        }
                    }

                    inkLabel("FACE · \(Portraits.name(portraitID))")
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 5), spacing: 8) {
                        ForEach(Portraits.ids, id: \.self) { id in
                            Button { portraitID = id } label: {
                                PortraitBadge(id: id, size: 52)
                                    .overlay(Circle().stroke(portraitID == id ? Ink.gold : .clear, lineWidth: 4))
                                    .scaleEffect(portraitID == id ? 1.08 : 1)
                            }
                            .buttonStyle(.plain)
                            .accessibilityAddTraits(portraitID == id ? .isSelected : [])
                        }
                    }

                    PixelButton("SAVE", icon: "checkmark") {
                        tried = true
                        guard problem == nil else { nameFocused = true; return }
                        var hero = editing ?? HeroCharacter(name: "", classID: classID, portraitID: portraitID)
                        hero.name = name.trimmingCharacters(in: .whitespaces)
                        hero.classID = classID
                        hero.portraitID = portraitID
                        roster.save(hero)
                        onClose()
                    }
                    .padding(.top, 6)
                    if let editing, roster.characters.count > 1 {
                        PixelButton("DELETE", icon: "trash", compact: true, tint: Color(red: 1, green: 0.45, blue: 0.4)) {
                            roster.delete(editing.id); onClose()
                        }
                        .frame(maxWidth: .infinity)
                    }
                }
                // Clear of the leather edge and the gold clasps.
                .padding(.horizontal, 40)
                .padding(.top, 48)
                .padding(.bottom, 52)
                .background {
                    // The PixelLab page's center is transparent: aged parchment underneath the frame.
                    ZStack {
                        RoundedRectangle(cornerRadius: 4)
                            .fill(RadialGradient(colors: [Color(red: 0.95, green: 0.89, blue: 0.75), Color(red: 0.86, green: 0.76, blue: 0.56)],
                                                 center: .center, startRadius: 40, endRadius: 520))
                            .padding(14)
                        FramePanel("spellbook_page", pixelScale: 1)
                    }
                }
                .padding(.horizontal, 8)
                .padding(.vertical, 12)
            }
            .scrollDismissesKeyboard(.interactively)
            }
        }
        .accessibilityAction(.escape, onClose)
        .onAppear { if editing == nil { nameFocused = true } }
    }

    /// Top left above the book (internal for `BackButtonTests`).
    var backButton: BackButton { BackButton(place: back, escape: true, action: onClose) }

    private func inkLabel(_ text: String) -> some View {
        HStack(spacing: 8) {
            Rectangle().fill(Ink.gold).frame(width: 14, height: 2)
            Text(text).font(.px(.caption, .bold)).foregroundStyle(Ink.gold)
            Rectangle().fill(Ink.gold.opacity(0.5)).frame(height: 2)
        }
        .padding(.top, 4)
    }
}
