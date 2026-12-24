#include "SceneAccessibility.h"
#include "MeshPage.h"
#include "AppDelegate.h"
#include "PlayerWidgets.h"
#include "SoundPlayer.h"
#include "SmoothInk.h"
#include "platform/android/jni/JniHelper.h"
#include "json/writer.h"
#include "json/stringbuffer.h"
#include <algorithm>
#include <cmath>
#include <set>

USING_NS_CC;
namespace {
const char* bridge = "com/ditto/runeraid/cocos/CocosReplayBridge";
const Color4B gold(255, 214, 94, 255), paper(242, 235, 217, 255), muted(186, 173, 209, 255),
    dark(20, 15, 28, 255);
const Color4F panel(.13f, .10f, .18f, .97f), border(.65f, .52f, .24f, 1);
void send(const std::string& action) {
    SoundPlayer::shared().cue("ui.tap");
    JniHelper::callStaticVoidMethod(bridge, "pick", "mesh/" + action);
}
std::string serialized(const rapidjson::Value& item) {
    rapidjson::StringBuffer buffer;
    rapidjson::Writer<rapidjson::StringBuffer> writer(buffer);
    item.Accept(writer);
    return buffer.GetString();
}
Label* label(Node* parent, const std::string& text, float sp, float density, Color4B color, Vec2 at,
             float width = 0, TextHAlignment align = TextHAlignment::CENTER) {
    const bool unicode = std::any_of(text.begin(), text.end(), [](unsigned char c) { return c >= 0x80; });
    auto l = unicode ? Label::createWithSystemFont(text, "kinbrava_pixel_bold.ttf", sp * density)
                     : Label::createWithTTF(text, "kinbrava_pixel_bold.ttf", sp * density);
    l->setScale(1 / density);
    l->setTextColor(color);
    if (width > 0) {
        l->setDimensions(width * density, sp * 1.55f * density);
        l->setAlignment(align, TextVAlignment::CENTER);
        l->setOverflow(Label::Overflow::SHRINK);
    }
    l->setPosition(at);
    parent->addChild(l);
    return l;
}
// Move a label so its texture starts on a whole screen pixel: a text texture drawn 1:1 but half a
// pixel off is filtered across two pixels and looks soft.
void snap(Label* l) {
    auto parent = l->getParent();
    if (!parent)
        return;
    const Vec2 corner = l->convertToWorldSpace(Vec2::ZERO);
    const Vec2 delta(std::round(corner.x) - corner.x, std::round(corner.y) - corner.y);
    const Vec2 here = parent->convertToWorldSpace(l->getPosition());
    l->setPosition(parent->convertToNodeSpace(here + delta));
}
void snapAll(Node* node) {
    for (auto child : node->getChildren()) {
        if (auto l = dynamic_cast<Label*>(child))
            snap(l);
        else
            snapAll(child);
    }
}
SmoothInk* ink(Node* parent, float pixel) {
    auto d = SmoothInk::create();
    d->setPixel(pixel);
    parent->addChild(d);
    return d;
}
SmoothInk* box(Node* parent, Rect r, Color4F fill, Color4F stroke, float pixel, float radius = 8) {
    auto d = ink(parent, pixel);
    d->panel(r, radius, fill, stroke);
    return d;
}
ui::Button* hit(Node* parent, Rect r, std::function<void()> action, const std::string& key = "",
                const std::string& title = "") {
    auto b = ui::Button::create();
    b->ignoreContentAdaptWithSize(false);
    b->setContentSize(r.size);
    b->setPosition(Vec2(r.getMidX(), r.getMidY()));
    b->setPropagateTouchEvents(true);
    if (!key.empty())
        sceneaccess::control(b, key, title, action);
    b->addClickEventListener([action](Ref*) { action(); });
    parent->addChild(b);
    return b;
}
void glyph(Node* parent, Rect r, const std::string& icon, Color4F color, float pixel) {
    auto d = ink(parent, pixel);
    d->setPosition(Vec2(r.getMidX(), r.getMidY()));
    const float stroke = 1.9f;
    auto line = [&](float x, float y, float xx, float yy) { d->line(Vec2(x, y), Vec2(xx, yy), stroke, color); };
    auto curve = [&](Vec2 a, Vec2 c, Vec2 b) {
        std::vector<Vec2> points;
        for (int i = 0; i <= 24; ++i) {
            const float t = i / 24.f;
            points.push_back(a * ((1 - t) * (1 - t)) + c * (2 * (1 - t) * t) + b * (t * t));
        }
        return points;
    };
    if (icon == "search") {
        d->ring(Vec2(-2, 2), 5.5f, stroke, color);
        line(2, -2, 7, -7);
    } else if (icon == "close") {
        line(-5, -5, 5, 5);
        line(-5, 5, 5, -5);
    } else if (icon == "reset") {
        d->ring(Vec2::ZERO, 6, stroke, color);
        line(-10, 0, -4, 0);
        line(4, 0, 10, 0);
        line(0, 4, 0, 10);
        line(0, -10, 0, -4);
    } else if (icon == "eye" || icon == "hidden") {
        auto outline = curve(Vec2(-9, 0), Vec2(0, 11), Vec2(9, 0));
        auto lower = curve(Vec2(9, 0), Vec2(0, -11), Vec2(-9, 0));
        outline.insert(outline.end(), lower.begin() + 1, lower.end() - 1);
        d->stroke(outline, true, stroke, color);
        d->disc(Vec2::ZERO, 2.5f, color);
        if (icon == "hidden")
            line(-8, 8, 8, -8);
    } else if (icon == "stars") {
        for (Vec2 at : {Vec2(-2, -1), Vec2(5, 5)}) {
            float a = at.x < 0 ? 7 : 3;
            d->fill({at + Vec2(0, a), at + Vec2(-2, 2), at + Vec2(-a, 0), at + Vec2(-2, -2), at + Vec2(0, -a),
                     at + Vec2(2, -2), at + Vec2(a, 0), at + Vec2(2, 2)},
                    color, &at);
        }
    } else {
        line(-6, 0, 6, 0);
        if (icon == "plus")
            line(0, -6, 0, 6);
    }
}
float clampZoom(float z) {
    return std::min(2.f, std::max(.25f, z));
}
} // namespace

bool MeshPage::init() {
    if (!Node::init())
        return false;
    density = JniHelper::callStaticFloatMethod(bridge, "displayDensity");
    font = JniHelper::callStaticFloatMethod(bridge, "displayFontScale");
    setName("PRESENCE");
    setScale(density);
    canvas = ui::Layout::create();
    canvas->setAnchorPoint(Vec2::ZERO);
    canvas->setClippingEnabled(true);
    canvas->setBackGroundColorType(ui::Layout::BackGroundColorType::SOLID);
    canvas->setBackGroundColor(Color3B(dark));
    addChild(canvas);
    world = Node::create();
    canvas->addChild(world);
    motes = SmoothInk::create();
    world->addChild(motes, -2);
    lines = SmoothInk::create();
    world->addChild(lines, -1);
    header = Node::create();
    addChild(header, 2);
    overlay = Node::create();
    canvas->addChild(overlay, 3);
    installGestures();
    scheduleUpdate();
    return true;
}

void MeshPage::rebuildHeader() {
    header->removeAllChildren();
    const float w = view.width;
    const float hh = 89 * font;
    const float searchH = 32 * font;
    box(header, Rect(0, 0, w, hh), panel, panel, 1 / density, 0);
    // The standard back button, top left (2026-12-17: it replaced CLOSE at the right). It leaves the graph at once
    // ("mesh/close"); the system Back closes an open card, the search or the focus first, as before.
    const float backH = 40; // the standard back row (PlayerWidgets.h)
    const float lead = 6 + player::kit::backButton(header, 6, hh - 26 * font + backH / 2, font, backWord,
                                                   backSpoken, [] { player::kit::pick("mesh/close"); });
    if (auto art = Sprite::create("icons/presence.png")) {
        art->getTexture()->setAliasTexParameters();
        art->setScale(31 / art->getContentSize().width);
        art->setPosition(Vec2(lead + 21, hh - 25 * font));
        header->addChild(art);
    }
    const float bodyW = std::max(1.f, w - lead - 56);
    label(header, "MESH", 22 * font, density, gold, Vec2(lead + 44 + bodyW / 2, hh - 17 * font), bodyW,
          TextHAlignment::LEFT);
    countText = label(header, "", 11 * font, density, muted, Vec2(lead + 44 + bodyW / 2, hh - 35 * font), bodyW,
                      TextHAlignment::LEFT);
    Rect field(12, 5, w - 24, searchH);
    box(header, field, Color4F(dark), Color4F(.42f, .36f, .48f, 1), 1 / density, 6);
    Rect find(13, 5, 32, searchH), clear(w - 45, 5, 32, searchH);
    glyph(header, find, "search", Color4F(muted), 1 / density);
    hit(header, find, [] { send("submit"); }, "submit", "Submit search");
    auto clearGroup = Node::create();
    clearGroup->setName("clear");
    header->addChild(clearGroup);
    glyph(clearGroup, clear, "close", Color4F(muted), 1 / density);
    hit(
        clearGroup, clear,
        [this] {
            search->setText("");
            send("clear");
        },
        "clear", "Clear search");
    const Size size(std::max(1.f, w - 96), searchH);
    // The Android editor measures the font in physical pixels and ignores parent scale.
    search = ui::EditBox::create(size * density, ui::Scale9Sprite::create());
    search->setScale(1 / density);
    search->setPosition(Vec2(w / 2, field.getMidY()));
    header->addChild(search);
    search->setFont("kinbrava_pixel_bold.ttf", 14 * font * density);
    search->setFontColor(Color3B(paper));
    search->setPlaceholderFont("kinbrava_pixel_bold.ttf", 14 * font * density);
    search->setPlaceholderFontColor(Color3B(muted));
    search->setPlaceHolder("Find a hero, #code or device");
    search->setInputMode(ui::EditBox::InputMode::SINGLE_LINE);
    search->setInputFlag(ui::EditBox::InputFlag::SENSITIVE);
    search->setReturnType(ui::EditBox::KeyboardReturnType::SEARCH);
    search->setDelegate(this);
    snapAll(header);
}
void MeshPage::editBoxTextChanged(ui::EditBox*, const std::string& text) {
    send("query/" + text);
}
void MeshPage::editBoxReturn(ui::EditBox*) {}
void MeshPage::editBoxEditingDidEndWithAction(ui::EditBox*, EditBoxEndAction action) {
    editing = false;
    if (action == EditBoxEndAction::RETURN)
        send("submit");
}

void MeshPage::stylePeer(Peer& p) {
    // Text and edges are drawn for the zoom they are seen at, so they stay sharp when zoomed.
    const float scale = density * peerZoom;
    const std::string appearance = p.kind + "\n" + p.title + "\n" + p.art + p.frame + (p.local ? "*" : "") + "\n" +
                                   std::to_string(peerZoom);
    if (appearance == p.appearance)
        return;
    p.appearance = appearance;
    p.node->removeAllChildren();
    auto shapes = ink(p.node, 1 / scale);
    // Sizes, strokes and colours follow the Apple viewer's MeshNode.
    if (p.kind == "hero") {
        Color4F frame = border;
        if (p.frame.size() == 6) {
            const unsigned rgb = std::stoul(p.frame, nullptr, 16);
            frame = Color4F(((rgb >> 16) & 255) / 255.f, ((rgb >> 8) & 255) / 255.f, (rgb & 255) / 255.f, 1);
        }
        shapes->panel(Rect(-31, -31, 62, 62), 4, panel, p.local ? Color4F(gold) : frame, p.local ? 1.5f : 1);
        auto sprite = Sprite::create(p.art);
        if (sprite) {
            sprite->getTexture()->setAliasTexParameters();
            sprite->setScale(56 / std::max(sprite->getContentSize().width, sprite->getContentSize().height));
            p.node->addChild(sprite);
        }
        auto name = label(p.node, p.title, 13, scale, p.local ? gold : paper, Vec2(0, -42));
        const float nameW = std::ceil(name->getBoundingBox().size.width);
        Color4F plate(dark);
        plate.a = .85f;
        shapes->panel(Rect(-nameW / 2 - 4, -51, nameW + 8, 18), 3, plate, Color4F(0, 0, 0, 0), 0);
        if (p.local) {
            shapes->panel(Rect(-15, 28, 30, 14), 3, Color4F(gold), Color4F(0, 0, 0, 0), 0);
            label(p.node, "YOU", 9, scale, dark, Vec2(0, 35));
        }
        p.hitSize = Size(std::max(62.f, nameW + 8), 90);
    } else {
        auto name = label(p.node, p.title, 12, scale, p.kind == "host" ? dark : Color4B::WHITE, Vec2::ZERO);
        p.hitSize = Size(std::ceil(name->getBoundingBox().size.width + 24), 26);
        Color4F fill = p.kind == "host"    ? Color4F(gold)
                       : p.kind == "cloud" ? Color4F(.69f, .32f, .87f, 1)
                       : p.local           ? Color4F(.04f, .52f, 1, 1)
                                           : Color4F(.20f, .62f, .35f, 1);
        Color4F stroke = fill;
        stroke.a = .8f;
        shapes->panel(Rect(-p.hitSize.width / 2, -13, p.hitSize.width, 26), 13, fill,
                      p.local ? Color4F(gold) : stroke, p.local ? 1.25f : 1);
    }
}
void MeshPage::sharpen() {
    const float scale = world->getScale();
    if (std::abs(1 / (density * scale) - linePixel) > linePixel * .01f)
        dirtyLines = true;
    if (!fingers.empty() || world->getNumberOfRunningActions() > 0 || std::abs(scale - peerZoom) < peerZoom * .08f)
        return;
    peerZoom = std::round(scale * 100) / 100;
    for (auto& item : peers)
        if (!item.second.leaving)
            stylePeer(item.second);
}
void MeshPage::apply(const rapidjson::Document& data) {
    auto px = Director::getInstance()->getVisibleSize();
    auto insets = currentSafeAreaInsets();
    const Size available((px.width - insets.left - insets.right) / density,
                         (px.height - insets.top - insets.bottom) / density);
    const bool resized = !view.equals(available);
    setPosition(Vec2(insets.left, insets.bottom));
    // The back button's word (Kotlin `CocosBack`: where Back goes from the graph).
    const bool hasBack = data.HasMember("back") && data["back"].IsObject();
    const std::string word = hasBack ? data["back"]["word"].GetString() : "MENU";
    const std::string spoken = hasBack ? data["back"]["spoken"].GetString() : "Back to the menu";
    // The header (and its back word) is rebuilt only while the search is not being edited; a word that changed meanwhile
    // stays pending (not stored) and is drawn by the next apply after editing ends (fix round 1).
    const bool backChanged = word != backWord || spoken != backSpoken;
    if (backChanged && !resized && search && !editing) {
        backWord = word;
        backSpoken = spoken;
        rebuildHeader();
    }
    if (resized) {
        view = available;
        canvas->setContentSize(Size(view.width, std::max(1.f, view.height - 89 * font)));
        header->setPositionY(canvas->getContentSize().height);
        // Keep the edit box alive during IME-induced height changes.
        const bool widthChanged = search && std::abs(search->getContentSize().width / density - (view.width - 96)) > 1;
        if (!search || (backChanged && !editing) || widthChanged) {
            editing = false;
            backWord = word;
            backSpoken = spoken;
            rebuildHeader();
        }
    }
    reduced = data["reduced"].GetBool();
    effects = data["effects"].GetBool();
    motes->setVisible(effects);
    const std::string q = data["query"].GetString();
    sceneaccess::control(search, "search", q.empty() ? "Search peers in the mesh" : "Search peers, " + q,
                         [this] { search->openKeyboard(); });
    if (!editing && q != search->getText())
        search->setText(q.c_str());
    header->getChildByName("clear")->setVisible(!q.empty());
    int count = data["count"].GetInt();
    countText->setString(std::to_string(count) + (count == 1 ? " peer" : " peers") + " · this device #" +
                         data["device"].GetString());
    snap(countText);
    const std::string nextFocus = data["focus"].GetString();
    const bool switched = nextFocus != focus, reset = resetRevision != data["reset"].GetInt();
    const bool first = resetRevision < 0;
    if (switched && focus.empty()) {
        beforePan = pan;
        beforeZoom = zoom;
        beforeAutoFit = autoFit;
    }
    focus = nextFocus;
    resetRevision = data["reset"].GetInt();
    std::set<std::string> seen;
    bool geometry = resized || switched || reset;
    for (auto& v : data["nodes"].GetArray()) {
        const std::string key = v["key"].GetString();
        seen.insert(key);
        auto& peer = peers[key];
        bool added = !peer.node;
        if (added) {
            peer.node = Node::create();
            peer.node->setCascadeOpacityEnabled(true);
            world->addChild(peer.node);
            peer.node->setOpacity(reduced ? 255 : 0);
            if (!reduced) {
                peer.node->setScale(.5f);
                peer.node->runAction(EaseSineOut::create(ScaleTo::create(.4f, 1)));
            }
        } else if (peer.leaving) {
            peer.node->stopAllActions();
            peer.node->setScale(1);
            peer.opacity = -1;
            peer.leaving = false;
            added = true;
        }
        Size old = peer.hitSize;
        peer.kind = v["kind"].GetString();
        peer.title = v["label"].GetString();
        peer.art = v["art"].GetString();
        peer.frame = v.HasMember("frame") ? v["frame"].GetString() : "";
        peer.local = v["local"].GetBool();
        stylePeer(peer);
        peer.active = v["active"].GetBool();
        const std::string name = v["label"].GetString();
        sceneaccess::control(
            peer.node, "peer/" + key, peer.active ? name : "", [key] { send("tap/" + key); }, peer.active,
            key == focus, {},
            Rect(-peer.hitSize.width / 2, -peer.hitSize.height / 2, peer.hitSize.width, peer.hitSize.height));
        Vec2 layout(v["x"].GetDouble(), v["y"].GetDouble());
        if (reset || switched)
            peer.pinned = false;
        if (added || !peer.layout.equals(layout) || switched || reset || !old.equals(peer.hitSize)) {
            peer.layout = layout;
            if (!peer.pinned) {
                peer.target = layout;
                peer.node->stopActionByTag(1);
                if (reduced || first)
                    peer.node->setPosition(layout);
                else {
                    auto move = EaseSineInOut::create(MoveTo::create(switched ? .3f : .5f, layout));
                    move->setTag(1);
                    peer.node->runAction(move);
                }
            }
            geometry = true;
        }
        int alpha = static_cast<int>(255 * v["alpha"].GetDouble());
        if (peer.opacity != alpha) {
            peer.opacity = alpha;
            peer.node->stopActionByTag(2);
            if (reduced)
                peer.node->setOpacity(alpha);
            else {
                auto fade = FadeTo::create(added ? .4f : switched ? .3f : .2f, alpha);
                fade->setTag(2);
                peer.node->runAction(fade);
            }
        }
    }
    for (auto it = peers.begin(); it != peers.end();) {
        if (seen.count(it->first)) {
            ++it;
            continue;
        }
        auto& peer = it->second;
        if (peer.leaving) {
            ++it;
            continue;
        }
        geometry = true;
        if (reduced) {
            peer.node->removeFromParent();
            it = peers.erase(it);
            continue;
        }
        peer.active = false;
        peer.leaving = true;
        sceneaccess::control(peer.node, "leaving", "", {});
        peer.node->stopAllActions();
        auto vanish = Spawn::create(FadeOut::create(.3f), ScaleTo::create(.3f, .5f),
                                    MoveTo::create(.3f, Vec2::ZERO), nullptr);
        const std::string key = it->first;
        peer.node->runAction(Sequence::create(EaseSineIn::create(vanish),
                                              CallFunc::create([this, key] { peers.erase(key); }),
                                              RemoveSelf::create(), nullptr));
        ++it;
    }
    std::string edges = serialized(data["edges"]);
    if (edges != linkKey) {
        std::map<std::string, float> previousAlpha;
        for (const auto& link : links)
            previousAlpha[link.id] = link.color.a;
        linkKey = std::move(edges);
        links.clear();
        for (auto& e : data["edges"].GetArray()) {
            Link link;
            link.id = e["id"].GetString();
            link.from = e["from"].GetString();
            link.to = e["to"].GetString();
            link.arc = e["arc"].GetBool();
            link.cloud = e.HasMember("cloud") && e["cloud"].GetBool();
            link.offset = e["offset"].GetDouble();
            unsigned c = e["color"].GetUint();
            link.color = Color4F(((c >> 16) & 255) / 255.f, ((c >> 8) & 255) / 255.f, (c & 255) / 255.f,
                                 e["alpha"].GetDouble());
            link.targetAlpha = link.color.a;
            const auto previous = previousAlpha.find(link.id);
            const bool isNew = previous == previousAlpha.end();
            if (!reduced)
                link.color.a = isNew ? 0 : previous->second;
            link.fadeRate = std::abs(link.targetAlpha - link.color.a) / (isNew      ? .4f
                                                                         : switched ? .3f
                                                                                    : .2f);
            for (auto& d : e["dash"].GetArray())
                link.dash.push_back(d.GetDouble());
            links.push_back(std::move(link));
        }
        dirtyLines = true;
    }
    if (reset) {
        autoFit = true;
        pan = Vec2::ZERO;
    }
    if (switched && focus.empty() && !reset) {
        autoFit = beforeAutoFit;
        pan = beforePan;
        zoom = beforeZoom;
        camera(true);
    }
    if (switched && !focus.empty())
        autoFit = true;
    if (geometry) {
        if (reset && !focus.empty()) {
            zoom = 1;
            pan = Vec2::ZERO;
            autoFit = false;
            camera(true);
        } else if (autoFit)
            fit(!first && !resized);
        else if (resized)
            camera(false);
        motion = .55f;
        idle = 0;
        dirtyLines = true;
    }
    rebuildOverlay(data, resized);
}

void MeshPage::fit(bool animate) {
    float x = 56, y = 44;
    for (const auto& item : peers) {
        const auto& p = item.second;
        if (!p.active)
            continue;
        x = std::max(x, std::abs(p.target.x) + p.hitSize.width / 2 + 16);
        y = std::max(y, std::abs(p.target.y) + p.hitSize.height / 2 + 16);
    }
    auto size = canvas->getContentSize();
    zoom = clampZoom(std::min({focus.empty() ? 1.f : 1.25f, size.width / (2 * x), size.height / (2 * y)}));
    pan = Vec2::ZERO;
    camera(animate);
}
void MeshPage::camera(bool animate) {
    const auto size = canvas->getContentSize();
    Vec2 position(size.width / 2 + pan.x, size.height / 2 + pan.y);
    world->stopAllActions();
    if (animate && !reduced)
        world->runAction(EaseSineInOut::create(
            Spawn::createWithTwoActions(MoveTo::create(.3f, position), ScaleTo::create(.3f, zoom))));
    else {
        world->setPosition(position);
        world->setScale(zoom);
    }
    if (zoomText) {
        zoomText->setString(std::to_string(int(std::round(zoom * 100))) + "%");
        snap(zoomText);
    }
}
void MeshPage::zoomAt(float factor, Vec2 from, Vec2 to) {
    const auto size = canvas->getContentSize();
    const Vec2 center(size.width / 2, size.height / 2);
    const float actual = world->getScale();
    zoom = clampZoom(actual * factor);
    pan = to - center - (from - world->getPosition()) * (zoom / actual);
    autoFit = false;
    idle = 0;
    camera(false);
}
std::string MeshPage::hitPeer(Vec2 at) const {
    Vec2 p = (at - world->getPosition()) / world->getScale();
    float best = 1e9f;
    std::string key;
    for (const auto& item : peers) {
        auto& peer = item.second;
        if (!peer.active)
            continue;
        Vec2 delta = p - peer.node->getPosition();
        if (std::abs(delta.x) > peer.hitSize.width / 2 + 4 ||
            std::abs(delta.y) > peer.hitSize.height / 2 + 4)
            continue;
        if (delta.lengthSquared() < best) {
            best = delta.lengthSquared();
            key = item.first;
        }
    }
    return key;
}
void MeshPage::installGestures() {
    auto event = EventListenerTouchOneByOne::create();
    event->setSwallowTouches(true);
    event->onTouchBegan = [this](Touch* t, Event*) {
        Vec2 p = canvas->convertToNodeSpace(t->getLocation());
        if (!Rect(Vec2::ZERO, canvas->getContentSize()).containsPoint(p))
            return false;
        if (fingers.empty()) {
            grabbed = hitPeer(p);
            multi = false;
            moved = false;
        } else {
            multi = true;
            grabbed.clear();
        }
        fingers[t->getID()] = {p, p};
        idle = 0;
        return true;
    };
    event->onTouchMoved = [this](Touch* t, Event*) {
        auto it = fingers.find(t->getID());
        if (it == fingers.end())
            return;
        Vec2 p = canvas->convertToNodeSpace(t->getLocation()), old = it->second.last;
        if (fingers.size() == 2) {
            auto other = it == fingers.begin() ? std::next(it) : fingers.begin();
            const Vec2 q = other->second.last;
            if (q.distance(old) > 1)
                zoomAt(q.distance(p) / q.distance(old), (old + q) / 2, (p + q) / 2);
            it->second.last = p;
            return;
        }
        if (!moved && p.distance(it->second.start) < 5)
            return;
        moved = true;
        idle = 0;
        auto peer = peers.find(grabbed);
        if (!multi && peer != peers.end()) {
            auto& v = peer->second;
            v.node->stopActionByTag(1);
            v.target = v.node->getPosition() + (p - old) / world->getScale();
            v.node->setPosition(v.target);
            v.pinned = true;
            dirtyLines = true;
            autoFit = false;
        } else {
            zoomAt(1, old, p);
        }
        it->second.last = p;
    };
    event->onTouchEnded = [this](Touch* t, Event*) {
        if (!multi && !moved && fingers.count(t->getID()))
            send(grabbed.empty() ? "empty" : "tap/" + grabbed);
        fingers.erase(t->getID());
        if (fingers.empty())
            grabbed.clear();
    };
    event->onTouchCancelled = [this](Touch* t, Event*) {
        multi = true;
        fingers.erase(t->getID());
    };
    getEventDispatcher()->addEventListenerWithSceneGraphPriority(event, canvas);
    auto mouse = EventListenerMouse::create();
    mouse->onMouseScroll = [this](EventMouse* e) {
        auto p = canvas->convertToNodeSpace(e->getLocation());
        if (e->getScrollY() != 0 && Rect(Vec2::ZERO, canvas->getContentSize()).containsPoint(p))
            zoomAt(std::exp(-e->getScrollY() * .10f), p, p);
    };
    getEventDispatcher()->addEventListenerWithSceneGraphPriority(mouse, canvas);
}

void MeshPage::drawEdges() {
    lines->clear();
    linePixel = 1 / (density * world->getScale());
    lines->setPixel(linePixel);
    // The Apple viewer's MeshLine: parallel transports shift both ends sideways, then a quadratic
    // curve bows to one side, or outward from the centre for links between two other peers.
    for (const auto& link : links) {
        auto from = peers.find(link.from), to = peers.find(link.to);
        if (from == peers.end() || to == peers.end())
            continue;
        Vec2 a = from->second.node->getPosition(), b = to->second.node->getPosition();
        const float dist = a.distance(b);
        if (dist < .1f)
            continue;
        const Vec2 side = Vec2(-(b - a).y, (b - a).x) / dist;
        a += side * link.offset;
        b += side * link.offset;
        const Vec2 mid = (a + b) / 2;
        Vec2 control = mid + side * std::min(60.f, dist * .15f);
        if (link.arc && mid.length() > 1)
            control = mid + mid.getNormalized() * std::min(90.f, dist * .25f);
        const int steps = std::max(16, std::min(96, int(dist * world->getScale() / 6)));
        std::vector<Vec2> curve;
        curve.reserve(steps + 1);
        for (int i = 0; i <= steps; ++i) {
            const float t = float(i) / steps;
            curve.push_back(a * ((1 - t) * (1 - t)) + control * (2 * (1 - t) * t) + b * (t * t));
        }
        lines->dashed(curve, link.dash, 2, link.color, true);
        if (link.cloud) {
            // The Apple MeshLine's cloud circles: one per 40 along the link, at least 3.
            const int count = std::max(3, int(dist / 40) - 1);
            Color4F dot = link.color;
            dot.a *= .8f;
            for (int i = 1; i <= count; ++i) {
                const float t = float(i) / (count + 1);
                lines->disc(a * ((1 - t) * (1 - t)) + control * (2 * (1 - t) * t) + b * (t * t), 3, dot);
            }
        }
    }
}
void MeshPage::drawMotes() {
    motes->clear();
    motes->setPixel(1 / (density * world->getScale()));
    for (int i = 1; i <= 160; ++i) {
        const float phase = i * 2.39996f;
        Vec2 center((i * 487 % 1409) - 704.f + 10 * std::sin(phase + moteTime * .16f),
                    (i * 571 % 1399) - 699.f + 10 * std::cos(phase + moteTime * .14f));
        float r = (i % 4 + 3) * .5f;
        Color4F color = i % 4 == 0 ? Color4F(gold) : Color4F(muted);
        color.a = .18f + .12f * (1 + std::sin(phase + moteTime * .4f));
        const float angle = i % 6 == 0 ? moteTime * .20f : 0;
        const Vec2 dx(r * std::cos(angle), r * std::sin(angle)), dy(-dx.y, dx.x);
        Vec2 corners[] = {center - dx - dy, center + dx - dy, center + dx + dy, center - dx + dy};
        motes->fill({corners[0], corners[1], corners[2], corners[3]}, color);
    }
}
void MeshPage::update(float dt) {
    sharpen();
    for (auto& link : links) {
        if (link.color.a == link.targetAlpha)
            continue;
        const float step = link.fadeRate * dt;
        link.color.a = link.color.a < link.targetAlpha ? std::min(link.targetAlpha, link.color.a + step)
                                                       : std::max(link.targetAlpha, link.color.a - step);
        dirtyLines = true;
    }
    if (motion > 0 || dirtyLines) {
        drawEdges();
        dirtyLines = false;
        motion -= dt;
    }
    if (idle < 3 && effects && (!reduced || moteTime == 0)) {
        moteTime += dt;
        drawMotes();
    }
    idle += dt;
}

void MeshPage::rebuildOverlay(const rapidjson::Document& data, bool resized) {
    std::string key = serialized(data["focusName"]) + serialized(data["results"]) +
                      serialized(data["legend"]) + serialized(data["query"]) +
                      (data["resultsOpen"].GetBool() ? "R" : "") + (data["controls"].GetBool() ? "C" : "") +
                      (effects ? "E" : "");
    if (data.HasMember("detail"))
        key += serialized(data["detail"]);
    if (!resized && key == chromeKey)
        return;
    chromeKey = std::move(key);
    std::map<std::string, float> offsets;
    for (const auto& item : lists) {
        const auto list = item.second;
        offsets[item.first] = list->getInnerContainerSize().height + list->getInnerContainerPosition().y -
                              list->getContentSize().height;
    }
    lists.clear();
    zoomText = nullptr;
    const std::string nextDetail = data.HasMember("detail") ? data["detail"]["key"].GetString() : "";
    auto oldDetail = overlay->getChildByName("mesh-detail");
    const bool changeDetail = nextDetail != shownDetail;
    if (changeDetail && oldDetail && !reduced && !resized) {
        sceneaccess::control(oldDetail, "closing", "", {});
        oldDetail->retain();
        oldDetail->removeFromParentAndCleanup(false);
        canvas->addChild(oldDetail, 4);
        oldDetail->release();
        getEventDispatcher()->pauseEventListenersForTarget(oldDetail, true);
        oldDetail->stopAllActions();
        oldDetail->runAction(Sequence::create(
            Spawn::createWithTwoActions(FadeOut::create(.15f), ScaleTo::create(.15f, .97f)),
            RemoveSelf::create(), nullptr));
    }
    shownDetail = nextDetail;
    overlay->removeAllChildren();
    const float w = canvas->getContentSize().width, h = canvas->getContentSize().height;
    const bool visible = data["controls"].GetBool();
    const float margin = 10, side = std::min(34.f, (w - 28) / 7.3f);
    float right = w - margin;
    const float percentWidth = 39;
    const float barWidth = 10 + (side + 4) * (visible ? 5 : 3) + (visible ? percentWidth + 3 : 0);
    box(overlay, Rect(right - barWidth + 4, margin - 4, barWidth, side + 8), panel, border, 1 / density);
    auto tool = [&](const std::string& icon, const std::string& title, std::function<void()> action,
                    bool on = true) {
        Rect r(right - side, margin, side, side);

        glyph(overlay, r, icon, on ? Color4F(gold) : Color4F(muted), 1 / density);
        hit(overlay, r, action, "tool/" + icon, title);
        right -= side + 4;
    };
    tool(visible ? "eye" : "hidden", visible ? "Hide graph controls" : "Show graph controls",
         [] { send("controls"); });
    tool(
        "stars", effects ? "Hide background effects" : "Show background effects", [] { send("effects"); },
        effects);
    if (visible) {
        Vec2 center(w / 2, h / 2);
        tool("plus", "Zoom in",
             [this, center] { zoomAt(1.f / std::max(.5f, 1.f / zoom - .1f) / zoom, center, center); });

        zoomText = label(overlay, std::to_string(int(std::round(zoom * 100))) + "%", 12, density, paper,
                         Vec2(right - percentWidth / 2, margin + side / 2));
        right -= percentWidth + 3;
        tool("minus", "Zoom out",
             [this, center] { zoomAt(1.f / std::min(4.f, 1.f / zoom + .1f) / zoom, center, center); });
    }
    tool("reset", "Reset view", [] { send("reset"); });
    if (visible) {
        const auto& legend = data["legend"];
        const float row = 18 * font;
        const float height = 30 * font + legend.Size() * row;
        const float bottom = w < 640 ? margin + side + 8 : margin;
        Rect r(margin, bottom, std::min(146.f * font, w - margin * 2), height);
        box(overlay, r, panel, border, 1 / density);
        label(overlay, "CONNECTIONS", 11 * font, density, gold, Vec2(r.getMidX(), r.getMaxY() - 14 * font),
              r.size.width - 20, TextHAlignment::LEFT);
        float cy = r.getMaxY() - 29 * font;
        auto legendInk = ink(overlay, 1 / density);
        for (const auto& entry : legend.GetArray()) {
            const unsigned argb = entry["color"].GetUint();
            Color4F color(((argb >> 16) & 255) / 255.f, ((argb >> 8) & 255) / 255.f, (argb & 255) / 255.f,
                          1);
            std::vector<float> pattern;
            for (const auto& n : entry["dash"].GetArray())
                pattern.push_back(n.GetDouble());
            legendInk->dashed({Vec2(margin + 10, cy), Vec2(margin + 56, cy)}, pattern, 2, color, true);
            if (std::string(entry["name"].GetString()) == "Cloud")
                legendInk->disc(Vec2(margin + 33, cy), 3, color);
            const float span = r.size.width - 72;
            label(overlay, entry["name"].GetString(), 10 * font, density, paper,
                  Vec2(margin + 64 + span / 2, cy), span, TextHAlignment::LEFT);
            cy -= row;
        }
    }
    if (!focus.empty()) {
        const std::string name = std::string("FOCUSED ON ") + data["focusName"].GetString();
        const float width = std::min(w - 20, float(42 + name.size() * 7 * font));
        Rect banner((w - width) / 2, h - 40 * font, width, 30 * font);
        box(overlay, banner, panel, border, 1 / density, 15 * font);
        label(overlay, name, 13 * font, density, gold, Vec2(banner.getMidX() - 12, banner.getMidY()),
              banner.size.width - 37);
        glyph(overlay, Rect(banner.getMaxX() - 30, banner.origin.y, 30, banner.size.height), "close",
              Color4F(muted), 1 / density);
        hit(overlay, banner, [] { send("unfocus"); }, "unfocus", name + ", exit focus");
    }
    auto scroll = [&](Node* parent, Rect rect, float contentHeight, const std::string& id) {
        auto list = ui::ScrollView::create();
        lists[id] = list;
        list->setDirection(ui::ScrollView::Direction::VERTICAL);
        list->setContentSize(rect.size);
        list->setPosition(rect.origin);
        list->setScrollBarEnabled(contentHeight > rect.size.height);
        float inner = std::max(contentHeight, rect.size.height);
        list->setInnerContainerSize(Size(rect.size.width, inner));
        float top = std::max(0.f, offsets[id]);
        list->setInnerContainerPosition(Vec2(0, std::min(0.f, rect.size.height - inner + top)));
        parent->addChild(list);
        return list->getInnerContainer();
    };
    if (data.HasMember("detail")) {
        const auto& d = data["detail"];
        hit(overlay, Rect(0, 0, w, h), [] { send("dismiss"); });
        auto layer = Node::create();
        layer->setName("mesh-detail");
        layer->setCascadeOpacityEnabled(true);
        layer->setContentSize(Size(w, h));
        layer->setAnchorPoint(Vec2(.5f, .5f));
        layer->setPosition(Vec2(w / 2, h / 2));
        overlay->addChild(layer);
        const float width = std::min(360.f, w - 16), pad = std::min(27.f, width * .07f);
        const float row = 30 * font,
                    contentH = d["rows"].Size() * row + (d["refocus"].GetBool() ? 42 * font : 0);
        const float height = std::max(1.f, std::min(h - 8, contentH + 64 * font + pad));
        Rect card((w - width) / 2, (h - height) / 2, width, height);
        box(layer, card, panel, border, 1 / density);
        auto frame = ui::Scale9Sprite::create(Rect(42, 51, 108, 158), "ui/hero_card_frame.png");
        if (frame) {
            frame->setScale(.5f);
            frame->setContentSize(card.size / .5f);
            frame->getSprite()->getTexture()->setAliasTexParameters();
            frame->setPosition(Vec2(card.getMidX(), card.getMidY()));
            layer->addChild(frame);
        }
        hit(layer, card, [] {});
        float top = card.getMaxY() - pad;
        label(layer, d["title"].GetString(), 18 * font, density, gold,
              Vec2(card.getMidX() - 16, top - 12 * font), width - 2 * pad - 30, TextHAlignment::LEFT);
        Rect close(card.getMaxX() - pad - 28, top - 26 * font, 28, 26 * font);
        glyph(layer, close, "close", Color4F(muted), 1 / density);
        hit(layer, close, [] { send("dismiss"); }, "dismiss", "Close peer details");
        const std::string subtitle = d["subtitle"].GetString();
        float subtitleH = subtitle.empty() ? 0.f : 15 * font;
        if (!subtitle.empty()) {
            label(layer, subtitle, 11 * font, density, muted, Vec2(card.getMidX(), top - 30 * font),
                  width - 2 * pad, TextHAlignment::LEFT);
        }
        Rect body(card.origin.x + pad, card.origin.y + pad, width - 2 * pad,
                  std::max(1.f, height - 2 * pad - 31 * font - subtitleH));
        auto items = scroll(layer, body, contentH, d["key"].GetString());
        float y = items->getContentSize().height - row / 2;
        for (const auto& field : d["rows"].GetArray()) {
            float leftW = body.size.width * .37f, valueW = body.size.width - leftW - 6;
            label(items, field[0].GetString(), 12 * font, density, muted, Vec2(leftW / 2, y), leftW,
                  TextHAlignment::LEFT);
            auto value = label(items, field[1].GetString(), 12 * font, density, paper,
                               Vec2(leftW + 6 + valueW / 2, y), valueW, TextHAlignment::LEFT);
            value->setDimensions(valueW * density, (row - 2) * density);
            y -= row;
        }
        if (d["refocus"].GetBool()) {
            label(items, "FOCUS THIS PEER", 14 * font, density, gold, Vec2(body.size.width / 2, 20 * font));
            hit(
                items, Rect(0, 0, body.size.width, 40 * font), [] { send("refocus"); }, "refocus",
                "Focus this peer");
        }
    }
    if (data["resultsOpen"].GetBool()) {
        const auto& results = data["results"];
        float width = std::min(290.f, w - 24), rowH = 32 * font;
        float need = results.Empty() ? rowH : results.Size() * rowH;
        float height = std::min(need, std::min(224.f * font, std::max(rowH, h * .6f)));
        Rect r(w - width - 12, h - height - 5, width, height);
        box(overlay, r, panel, border, 1 / density);
        auto items = scroll(overlay, r, need, "search:" + std::string(data["query"].GetString()));
        if (results.Empty())
            label(items, std::string("No peers match “") + data["query"].GetString() + "”", 13 * font,
                  density, muted, Vec2(width / 2, height / 2));
        float y = items->getContentSize().height;
        for (const auto& m : results.GetArray()) {
            const bool local = m["local"].GetBool();
            const float nameWidth = width * .53f;
            const std::string title = std::string(m["name"].GetString()) + (local ? " (this device)" : "");
            label(items, title, 13 * font, density, local ? gold : paper,
                  Vec2(10 + nameWidth / 2, y - rowH / 2), nameWidth, TextHAlignment::LEFT);
            const float keyWidth = width - nameWidth - 26;
            label(items, m["shortKey"].GetString(), 10 * font, density, muted,
                  Vec2(width - 10 - keyWidth / 2, y - rowH / 2), keyWidth, TextHAlignment::RIGHT);
            const std::string id = m["key"].GetString();
            hit(items, Rect(0, y - rowH, width, rowH), [id] { send("pick/" + id); }, "result/" + id, title);
            y -= rowH;
        }
    }
    snapAll(overlay);
    if (auto layer = overlay->getChildByName("mesh-detail"); layer && changeDetail && !reduced) {
        layer->setScale(.97f);
        layer->setOpacity(0);
        layer->runAction(Spawn::createWithTwoActions(FadeIn::create(.15f), ScaleTo::create(.15f, 1)));
    }
}
