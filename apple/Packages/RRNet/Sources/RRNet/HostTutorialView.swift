import SwiftUI

/// The host guide replaces the menu in the current window. Resizing changes the
/// layout around the selected lesson, without resetting it or touching the table.
struct HostTutorialView: View {
    let onClose: () -> Void
    @Environment(\.dynamicTypeSize) private var textSize
    @State private var selected: String?
    @State private var player = false

    private static let menu = NativeGame.query("tutorial", ["route": "server"])
    private static let topics = menu.rows.list.flatMap(\.list)

    var body: some View {
        if player {
            TutorialView(server: true) { player = false }
        } else {
            GeometryReader { area in
                let layout = HostTutorialLayout(width: area.size.width, height: area.size.height, largeText: textSize.isAccessibilitySize)
                let current = selected ?? (layout.showsTopics ? Self.topics.first?.action.text : nil)
                let backToTopics = !layout.showsTopics && selected != nil
                let back = {
                    if backToTopics { selected = nil } else { onClose() }
                }
                VStack(spacing: 10) {
                    HStack {
                        BackButton(place: backToTopics ? .tutorial : .menu, escape: true, action: back)
                            .padding(.horizontal, 14)
                            .background { FramePanel("button_frame", pixelScale: 0.34) }
                        Spacer()
                        Text(Self.menu.title.text).font(.px(.title, .bold)).foregroundStyle(Palette.gold)
                            .accessibilityAddTraits(.isHeader)
                    }
                    .clearsWindowControls()
                    if layout.topicBar {
                        LazyVGrid(columns: Array(repeating: GridItem(.flexible()), count: 3)) {
                            ForEach(Self.topics, id: \.action.text) { topic in
                                TopicButton(item: topic, selected: topic.action.text == current, labelOnly: true, choose: choose)
                            }
                        }
                    }
                    HStack(alignment: .top, spacing: 16) {
                        if layout.sidebar || current == nil {
                            HostTopics(topics: Self.topics, prompt: Self.menu.prompt.text,
                                       selected: current, columns: layout.sidebar ? 1 : layout.columns, choose: choose)
                                .frame(width: layout.sidebar ? layout.sidebarWidth : nil)
                        }
                        if let current {
                            HostLesson(route: current, columns: layout.columns, compact: area.size.height < 950, choose: choose)
                                .id(current)
                        }
                    }
                }
                .padding(layout.margin)
                .frame(width: area.size.width, height: area.size.height, alignment: .top)
                .accessibilityAction(.escape, back)
            }
            .foregroundStyle(Palette.text)
            .background { RoomBackdropView(wing: "training_hall").overlay(.black.opacity(0.52)).ignoresSafeArea() }
        }
    }

    private func choose(_ route: String) {
        if route == "server/player" { player = true }
        else { selected = route }
    }
}

struct HostTutorialLayout {
    let margin: CGFloat
    let sidebar: Bool
    let topicBar: Bool
    var showsTopics: Bool { sidebar || topicBar }
    let sidebarWidth: CGFloat
    let columns: Int

    init(width: CGFloat, height: CGFloat, largeText: Bool) {
        margin = width >= 1300 ? 24 : 16
        sidebar = width >= (largeText ? 1300 : 960)
        topicBar = !sidebar && !largeText && width >= 680 && height >= 480
        sidebarWidth = sidebar ? min(440, max(290, width * 0.28)) : 0
        let available = width - 2 * margin - sidebarWidth - (sidebar ? 16 : 0)
        columns = min(3, max(1, Int((available + 14) / (largeText ? 620 : 344))))
    }
}

private struct HostTopics: View {
    let topics: [RuleValue]
    let prompt: String
    let selected: String?
    let columns: Int
    let choose: (String) -> Void

    var body: some View {
        ScrollView {
            VStack(spacing: 10) {
                Text(prompt).font(.px(.callout)).multilineTextAlignment(.center)
                    .padding(.horizontal, 16).padding(.vertical, 12).frame(maxWidth: .infinity)
                    .background { FramePanel("message_frame", pixelScale: 0.38) }
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: columns), spacing: 10) {
                    ForEach(topics, id: \.action.text) { topic in
                        TopicButton(item: topic, selected: topic.action.text == selected, choose: choose)
                    }
                }
            }
        }
        .scrollBounceBehavior(.basedOnSize)
    }
}

private struct TopicButton: View {
    let item: RuleValue
    let selected: Bool
    var labelOnly = false
    let choose: (String) -> Void

    var body: some View {
        Button(action: Tap.sound { choose(item.action.text) }) {
            HStack(spacing: 9) {
                TutorialIcon(art: item.art.text, size: labelOnly ? 30 : 38)
                VStack(alignment: .leading, spacing: 2) {
                    Text(item.label.text).font(.px(.title3, .bold))
                        .foregroundStyle(selected ? Palette.background : Palette.gold)
                    if !labelOnly && !item.detail.text.isEmpty {
                        Text(item.detail.text).font(.px(.callout))
                            .foregroundStyle(selected ? Palette.background : Palette.text)
                    }
                }
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 16).padding(.vertical, 10)
            .frame(minHeight: labelOnly ? 72 : 64)
            .background { FramePanel(selected ? "button_frame_on" : item.frame.text, pixelScale: 0.4) }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

private struct HostLesson: View {
    let route: String
    let columns: Int
    let compact: Bool
    let choose: (String) -> Void

    var body: some View {
        let lesson = NativeGame.query("tutorial", ["route": route])
        let items = lesson.rows.list.flatMap(\.list)
        ScrollView {
            VStack(spacing: 10) {
                VStack(spacing: 6) {
                    Text(lesson.title.text).font(.px(.title, .bold)).foregroundStyle(Palette.gold)
                        .accessibilityAddTraits(.isHeader)
                    Text(lesson.prompt.text).font(.px(compact ? .body : .title3))
                }
                .multilineTextAlignment(.center)
                .padding(.horizontal, 18).padding(.vertical, compact ? 12 : 18).frame(maxWidth: .infinity)
                .background { FramePanel("message_frame", pixelScale: 0.4) }
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 14, alignment: .top), count: columns), spacing: 10) {
                    ForEach(items, id: \.label.text) { item in
                        if item.action.text.isEmpty {
                            HostInstruction(item: item, compact: compact)
                        } else {
                            TopicButton(item: item, selected: false, choose: choose)
                        }
                    }
                }
            }
        }
        .scrollBounceBehavior(.basedOnSize)
    }
}

private struct HostInstruction: View {
    let item: RuleValue
    let compact: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: compact ? 5 : 8) {
            HStack(spacing: 10) {
                TutorialIcon(art: item.art.text, size: compact ? 30 : 42)
                Text(item.label.text).font(.px(.title3, .bold)).foregroundStyle(Palette.gold)
            }
            Text(item.detail.text).font(.px(size: compact ? 17 : 19))
        }
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 18).padding(.vertical, compact ? 13 : 20)
        .background { FramePanel(item.frame.text, pixelScale: 0.4) }
        .accessibilityElement(children: .combine)
    }
}

private struct TutorialIcon: View {
    let art: String
    let size: CGFloat

    var body: some View {
        if let image = UIArt.icon(art) {
            Image(decorative: image, scale: 1).resizable().interpolation(.none)
                .scaledToFit().frame(width: size, height: size)
        }
    }
}
