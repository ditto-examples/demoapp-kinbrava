#include "RaidPlayingCard.h"
#include "renderer/ccShaders.h"
#include "renderer/backend/Device.h"
#include "renderer/backend/ProgramCache.h"
#include "ui/CocosGUI.h"
#include <algorithm>
#include <cmath>

USING_NS_CC;
namespace {
constexpr auto frag = R"(
#ifdef GL_ES
precision mediump float;
#endif
varying lowp vec4 v_fragmentColor;
varying mediump vec2 v_texCoord;
uniform sampler2D u_texture;
uniform vec2 u_tone;
void main() {
    vec4 c = texture2D(u_texture, v_texCoord);
    float luminance = dot(c.rgb, vec3(0.2126, 0.7152, 0.0722));
    c.rgb = mix(vec3(luminance), c.rgb, u_tone.x) + u_tone.y * c.a;
    gl_FragColor = v_fragmentColor * c;
})";

const Color4B gold(255, 215, 94, 255);
Color4F bannerColor(int rgb) {
    return Color4F(Color3B((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255));
}

Label* cardText(Node* parent, const char* value, float sp, float density, Color4B color, bool bold = true) {
    auto label = Label::createWithTTF(value, bold ? "pixelify_sans_bold.ttf" : "pixelify_sans_medium.ttf",
                                      sp * density);
    label->setScale(1 / density);
    label->setTextColor(color);
    label->setAlignment(TextHAlignment::CENTER, TextVAlignment::CENTER);
    label->setOverflow(Label::Overflow::SHRINK);
    parent->addChild(label, 4);
    return label;
}

void fit(Label* label, const Rect& box, bool wrap) {
    label->enableWrap(wrap);
    label->setDimensions(std::max(1.f, box.size.width) / label->getScale(),
                         std::max(1.f, box.size.height) / label->getScale());
    label->setPosition(Vec2(box.getMidX(), box.getMidY()));
}

void box(DrawNode* ink, Rect rect, Color4F fill) {
    ink->drawSolidRect(rect.origin, Vec2(rect.getMaxX(), rect.getMaxY()), fill);
    ink->drawRect(rect.origin, Vec2(rect.getMaxX(), rect.getMaxY()), Color4F::BLACK);
}

void octagon(DrawNode* ink, Vec2 center, float radius, Color4F color) {
    Vec2 points[8];
    for (int i = 0; i < 8; ++i) {
        const float angle = (i + .5f) * static_cast<float>(M_PI) / 4;
        points[i] = center + radius * Vec2(std::cos(angle), std::sin(angle));
    }
    ink->drawSolidPoly(points, 8, color);
}
} // namespace

void RaidPlayingCard::layout(const rapidjson::Value& card, Size size, float density, float font, bool shortCard) {
    if (face && size.equals(getContentSize()) && shortLayout == shortCard) return;
    setContentSize(size);
    setCascadeOpacityEnabled(true);
    shortLayout = shortCard;
    const float w = size.width, h = size.height;
    const float margin = std::ceil(8 * std::max(1.f, font)); // gem and tag extend beyond the frame
    const int pixelsW = std::ceil((w + 2 * margin) * density), pixelsH = std::ceil((h + 2 * margin) * density);
    auto texture = RenderTexture::create(pixelsW, pixelsH);
    if (!texture) return;
    if (face) face->removeFromParent();
    face = texture;
    addChild(face);
    face->setCascadeOpacityEnabled(true);
    auto sprite = face->getSprite();
    sprite->setAnchorPoint(Vec2::ZERO);
    sprite->setPosition(Vec2(-margin, -margin));
    sprite->setScale(1 / density);
    sprite->getTexture()->setAliasTexParameters();
    auto cache = backend::ProgramCache::getInstance();
    auto program = cache->getCustomProgram("raid-card-tone");
    if (!program) {
        program = backend::Device::getInstance()->newProgram(positionTextureColor_vert, frag);
        cache->addCustomProgram("raid-card-tone", program);
    }
    auto state = new backend::ProgramState(program);
    sprite->setProgramState(state);
    state->release();
    toneLocation = sprite->getProgramState()->getUniformLocation("u_tone");
    lastSaturation = -1;

    auto source = Node::create();
    face->addChild(source); // RenderTexture only draws its sprite during ordinary visits.
    source->setPosition(Vec2(margin, margin) * density);
    source->setScale(density);
    const auto& borders = card["borders"];
    const float l = borders[0].GetInt(), r = borders[1].GetInt(), t = borders[2].GetInt(), b = borders[3].GetInt();
    const float scale = std::max(.4f, std::min(w / (195 * 1.2f), h / (300 * .85f)));
    if (auto frame = ui::Scale9Sprite::create(Rect(l, t, 195 - l - r, 300 - t - b), card["frame"].GetString())) {
        frame->setContentSize(size / scale);
        frame->setScale(scale);
        frame->setPosition(size / 2);
        source->addChild(frame);
    }
    auto ink = DrawNode::create();
    source->addChild(ink, 2);
    const float left = l * scale - 3, bottom = b * scale - 3;
    const float span = std::max(1.f, w - left - (r * scale - 3));
    const float innerH = std::max(1.f, h - bottom - (t * scale - 3));
    const float ruleH = std::min((shortCard ? 20 : 30) * font + 4, innerH * .45f);
    const float nameH = std::min(12 * font + 3, innerH * .24f);
    const Rect rules(left, bottom, span, ruleH), name(left, rules.getMaxY() + 3, span, nameH);
    const Rect picture(left, name.getMaxY() + 3, span, std::max(1.f, innerH - ruleH - nameH - 6));
    box(ink, rules, Color4F(.95f, .89f, .75f, 1));
    box(ink, name, bannerColor(card["banner"].GetInt()));
    if (auto art = Sprite::create(card["image"].GetString())) {
        art->getTexture()->setAliasTexParameters();
        const Size image = art->getContentSize();
        const float cover = std::max(span / image.width, picture.size.height / image.height);
        const Size crop = picture.size / cover;
        art->setTextureRect(Rect((image.width - crop.width) / 2, (image.height - crop.height) / 2, crop.width, crop.height));
        art->setScale(cover);
        art->setPosition(Vec2(picture.getMidX(), picture.getMidY()));
        source->addChild(art, 1);
    }
    ink->drawRect(picture.origin, Vec2(picture.getMaxX(), picture.getMaxY()), Color4F::BLACK);
    if (picture.size.height > 4)
        ink->drawRect(picture.origin + Vec2(1.5f, 1.5f), Vec2(picture.getMaxX() - 1.5f, picture.getMaxY() - 1.5f),
                      Color4F(.78f, .63f, .38f, 1));
    fit(cardText(source, card["text"].GetString(), 10 * font, density, Color4B(26, 15, 33, 255)),
        Rect(left + 2, name.origin.y, span - 4, nameH), false);
    fit(cardText(source, card["detail"].GetString(), 9 * font, density, Color4B(43, 26, 15, 255), false),
        Rect(left + 2, bottom + 1, span - 4, ruleH - 2), true);
    const float diameter = std::min(25 * font, w * .43f);
    const Vec2 center(diameter / 2 - 5, h + 6 - diameter / 2);
    // DrawNode batches lines separately from triangles. Keep the overlaid gem above the picture outline.
    auto gem = DrawNode::create();
    source->addChild(gem, 3);
    octagon(gem, center, diameter * .54f, Color4F(.91f, .77f, .42f, 1));
    octagon(gem, center, diameter * .47f, Color4F::BLACK);
    octagon(gem, center, diameter * .41f, Color4F(.18f, .50f, .85f, 1));
    auto cost = cardText(source, std::to_string(card["cost"].GetInt()).c_str(), 13 * font, density, Color4B::WHITE);
    fit(cost, Rect(center.x - diameter / 2, center.y - diameter / 2, diameter, diameter), false);
    auto tag = cardText(source, card["tag"].GetString(), 7 * font, density, gold);
    const float tagW = std::min(w, tag->getContentSize().width / density + 8);
    const Rect pill((w - tagW) / 2, -5, tagW, 9 * font + 2);
    box(ink, pill, Color4F::BLACK);
    ink->drawRect(pill.origin, Vec2(pill.getMaxX(), pill.getMaxY()), Color4F(gold));
    fit(tag, pill, false);

    face->beginWithClear(0, 0, 0, 0);
    source->visit(Director::getInstance()->getRenderer(), Mat4::IDENTITY, Node::FLAGS_TRANSFORM_DIRTY);
    face->end();
}

void RaidPlayingCard::appearance(bool affordable, bool down, float lift) {
    if (!face) return;
    const float saturation = affordable ? 1.f : .25f;
    if (lastSaturation != saturation || lastLift != lift) {
        const float tone[] = {saturation, lift * .06f};
        face->getSprite()->getProgramState()->setUniform(toneLocation, tone, sizeof(tone));
        lastSaturation = saturation;
        lastLift = lift;
    }
    face->getSprite()->setOpacity(std::lround(255 * (affordable ? 1.f : .55f) * (down ? .4f : 1.f)));
}
