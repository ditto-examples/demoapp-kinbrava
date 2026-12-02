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

// Blur the cached face alpha in two directions at one texel per layout point. Pack the
// SwiftUI shadow radii into a single mask so lift, affordability and tint never reblur a card.
constexpr auto blurFrag = R"(
#ifdef GL_ES
precision mediump float;
#endif
varying lowp vec4 v_fragmentColor;
varying mediump vec2 v_texCoord;
uniform sampler2D u_texture;
uniform vec3 u_step;
void main() {
    vec2 sum = vec2(0.0), total = vec2(0.0);
    for (int i = -12; i <= 12; ++i) {
        float k = float(i);
        vec4 c = texture2D(u_texture, v_texCoord + k * u_step.xy);
        vec2 weight = exp(-k*k * vec2(0.125, 0.03125));
        sum += mix(c.rg, c.aa, u_step.z) * weight;
        total += weight;
    }
    vec4 center = texture2D(u_texture, v_texCoord);
    gl_FragColor = vec4(sum / total, mix(center.b, center.a, u_step.z), 1.0) * v_fragmentColor.a;
})";

// The second gold shadow in SwiftUI blurs the face AND its first gold shadow.
// For face opacity q, their composite alpha is q*(face+broad) - q*q*face*broad.
// Keep both blurred terms so crossing a power threshold only changes a uniform.
constexpr auto closeBlurFrag = R"(
#ifdef GL_ES
precision mediump float;
#endif
varying lowp vec4 v_fragmentColor;
varying mediump vec2 v_texCoord;
uniform sampler2D u_texture;
uniform vec3 u_step;
void main() {
    vec2 sum = vec2(0.0);
    float total = 0.0;
    for (int i = -5; i <= 5; ++i) {
        float k = float(i);
        vec4 c = texture2D(u_texture, v_texCoord + k * u_step.xy);
        float w = exp(-k*k * 0.2222222);
        sum += mix(c.ba, vec2(0.5*(c.b+c.g), c.b*c.g), u_step.z) * w;
        total += w;
    }
    gl_FragColor = vec4(texture2D(u_texture, v_texCoord).rg, sum / total) * v_fragmentColor.a;
})";

constexpr auto shadowFrag = R"(
#ifdef GL_ES
precision mediump float;
#endif
varying lowp vec4 v_fragmentColor;
varying mediump vec2 v_texCoord;
uniform sampler2D u_texture;
uniform vec4 u_hint;
uniform vec3 u_style; // lift, face opacity from power, hand opacity from player state
void main() {
    vec4 mask = texture2D(u_texture, v_texCoord);
    float lift = u_style.x;
    float rest = mask.r * u_hint.a * u_style.y * (1.0 - lift);
    float broad = mask.g * u_style.y;
    float close = 0.7 * u_style.y * (2.0 * mask.b - u_style.y * mask.a);
    float selected = (broad + close * (1.0 - broad)) * lift;
    vec3 gold = vec3(1.0, 0.84, 0.37);
    gl_FragColor = vec4(u_hint.rgb * rest + gold * selected, rest + selected)
                   * (v_fragmentColor.a * u_style.z);
})";

backend::ProgramState* useShader(Sprite* sprite, const char* key, const char* fragment) {
    auto cache = backend::ProgramCache::getInstance();
    auto program = cache->getCustomProgram(key);
    if (!program) {
        program = backend::Device::getInstance()->newProgram(positionTextureColor_vert, fragment);
        cache->addCustomProgram(key, program);
    }
    auto state = new backend::ProgramState(program);
    sprite->setProgramState(state);
    state->release();
    return sprite->getProgramState();
}

void blurPass(RenderTexture* input, RenderTexture* output, Size outputSize, bool horizontal, bool closeShadow) {
    auto image = input->getSprite();
    auto texture = image->getTexture();
    auto sample = Sprite::createWithTexture(texture, image->getTextureRect());
    sample->setFlippedY(image->isFlippedY());
    sample->setAnchorPoint(Vec2::ZERO);
    sample->setScaleX(outputSize.width / sample->getContentSize().width);
    sample->setScaleY(outputSize.height / sample->getContentSize().height);
    sample->setBlendFunc(BlendFunc::DISABLE); // RGBA are independent mask values.
    auto state = useShader(sample, closeShadow ? "raid-card-close-blur" : "raid-card-blur",
                           closeShadow ? closeBlurFrag : blurFrag);
    // Convert a 2-point tap spacing to the source texture's normalized coordinates.
    const float step[] = {horizontal ? 2.f / (texture->getPixelsWide() * sample->getScaleX()) : 0,
                          horizontal ? 0 : 2.f / (texture->getPixelsHigh() * sample->getScaleY()),
                          horizontal ? 1.f : 0.f};
    state->setUniform(state->getUniformLocation("u_step"), step, sizeof(step));
    output->addChild(sample);
    output->beginWithClear(0, 0, 0, 0);
    sample->visit(Director::getInstance()->getRenderer(), Mat4::IDENTITY, Node::FLAGS_TRANSFORM_DIRTY);
    output->end();
}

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
    hintColor = card.HasMember("hintColor") ? card["hintColor"].GetInt() : -1;
    if (face && size.equals(getContentSize()) && shortLayout == shortCard) return;
    setContentSize(size);
    setCascadeOpacityEnabled(true);
    shortLayout = shortCard;
    const float w = size.width, h = size.height;
    const float margin = std::ceil(8 * std::max(1.f, font)) + 24; // gem, tag and the widest blur
    const int pixelsW = std::ceil((w + 2 * margin) * density), pixelsH = std::ceil((h + 2 * margin) * density);
    auto texture = RenderTexture::create(pixelsW, pixelsH);
    if (!texture) return;
    if (shadow) {
        shadow->removeFromParent();
        shadow = nullptr;
    }
    if (face) face->removeFromParent();
    face = texture;
    addChild(face);
    face->setCascadeOpacityEnabled(true);
    auto sprite = face->getSprite();
    sprite->setAnchorPoint(Vec2::ZERO);
    sprite->setPosition(Vec2(-margin, -margin));
    sprite->setScale(1 / density);
    sprite->getTexture()->setAliasTexParameters();
    toneLocation = useShader(sprite, "raid-card-tone", frag)->getUniformLocation("u_tone");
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

void RaidPlayingCard::makeShadow() {
    auto image = face->getSprite();
    const Size size = image->getContentSize() * image->getScale();
    const Size pixels(std::ceil(size.width), std::ceil(size.height));
    auto scratch = RenderTexture::create(pixels.width, pixels.height);
    auto broad = RenderTexture::create(pixels.width, pixels.height);
    auto closeScratch = RenderTexture::create(pixels.width, pixels.height);
    auto result = RenderTexture::create(pixels.width, pixels.height);
    if (!scratch || !broad || !closeScratch || !result) return;
    blurPass(face, scratch, pixels, true, false);
    blurPass(scratch, broad, pixels, false, false);
    blurPass(broad, closeScratch, pixels, true, true);
    blurPass(closeScratch, result, pixels, false, true);
    // The intermediate targets own queued renderer commands through the end of this frame.
    // Cocos autoreleases the targets after drawing; the displayed sprite only needs the last mask.
    shadow = result;
    shadow->setCascadeOpacityEnabled(true);
    addChild(shadow, -1);
    auto sprite = shadow->getSprite();
    sprite->setAnchorPoint(Vec2::ZERO);
    sprite->setPosition(image->getPosition());
    sprite->setScaleX(size.width / pixels.width);
    sprite->setScaleY(size.height / pixels.height);
    auto state = useShader(sprite, "raid-card-shadow", shadowFrag);
    shadowColorLocation = state->getUniformLocation("u_hint");
    shadowStyleLocation = state->getUniformLocation("u_style");
}

void RaidPlayingCard::appearance(bool affordable, bool down, float lift) {
    if (!face) return;
    const float saturation = affordable ? 1.f : .25f;
    const bool showShadow = hintColor >= 0 || lift > 0;
    if (showShadow && !shadow) makeShadow();
    if (shadow) shadow->setVisible(showShadow);
    if (lastSaturation == saturation && lastLift == lift && lastHint == hintColor && lastDown == down) return;
    const float tone[] = {saturation, lift * .06f};
    face->getSprite()->getProgramState()->setUniform(toneLocation, tone, sizeof(tone));
    const float opacity = affordable ? 1.f : .55f;
    face->getSprite()->setOpacity(std::lround(255 * opacity * (down ? .4f : 1.f)));
    if (shadow && showShadow) {
        const Color4F tint = hintColor >= 0 ? bannerColor(hintColor) : Color4F::BLACK;
        const float color[] = {tint.r, tint.g, tint.b, hintColor >= 0 ? .75f : 0.f};
        const float style[] = {lift, opacity, down ? .4f : 1.f};
        auto state = shadow->getSprite()->getProgramState();
        state->setUniform(shadowColorLocation, color, sizeof(color));
        state->setUniform(shadowStyleLocation, style, sizeof(style));
    }
    lastHint = hintColor;
    lastDown = down;
    lastSaturation = saturation;
    lastLift = lift;
}
