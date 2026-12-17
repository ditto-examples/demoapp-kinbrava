#pragma once
// The player pages' shared drawing helpers (defined in PlayerPage.cpp), for the pages kept in their own files
// (TournamentPage.cpp). Layout and drawing only: every word and rule comes from the Kotlin page JSON.
#include "SceneAccessibility.h"
#include "cocos2d.h"
#include "json/document.h"
#include "ui/UIButton.h"
#include "ui/UIScrollView.h"
#include <functional>
#include <string>

namespace player {
namespace kit {
enum class ButtonContent { Leading, Center, Sparkles, Plus };

/** A pixel-art sprite [width] wide (and at most [maxHeight] high), added to [parent]. Null when the file is missing. */
cocos2d::Sprite* picture(cocos2d::Node* parent, const std::string& path, float width, float maxHeight = 0);
/** Text in the Pixelify face (the system font for non-ASCII text), at [size] points. */
cocos2d::Label* label(cocos2d::Node* parent, const std::string& text, float size, const cocos2d::Color4B& color,
                      bool bold = true);
/** Wrapping text anchored at its top-left corner. */
cocos2d::Label* leftText(cocos2d::Node* parent, const std::string& value, float size, const cocos2d::Color4B& color,
                         float x, float top, float width, bool bold);
/** Scales [text] down to [width] when it is wider. */
void fit(cocos2d::Label* text, float width);
// One tap on a player page: the tap (or back) cue, then the bridge.
void pick(const std::string& action);
sceneaccess::Action playerAction(const std::string& id);
/** An invisible tap target that picks [action] (and its accessibility control). */
cocos2d::ui::Button* textHit(cocos2d::Node* parent, const std::string& action, float x, float y, float width,
                             float height, const std::string& title, bool selected = false, bool enabled = true,
                             sceneaccess::Action hold = {});
/** The pixel button frame with its title (and icon). */
void button(cocos2d::Node* parent, const std::string& text, const std::string& action, const std::string& icon,
            bool enabled, float x, float y, float w, float font, float height = 56,
            ButtonContent alignment = ButtonContent::Leading, const std::string& accessibility = "");
/**
 * The standard back button (2026-12-17, every screen the player leaves): a gold chevron and the place it returns to
 * in the pixel font ("‹ MENU"), in a 40-point row whose top-left corner is ([x], [top]), with a 48-point tap target
 * centred on the row, TalkBack label [spoken] ("Back to the menu") and the `ui.back` cue. Its word stops growing at
 * 1.4× the font, as the chevron does. A tap picks "back" (PlayerNavigation's Back, as the system gesture), or runs
 * [tap] (with its own pick). Returns its width.
 */
float backButton(cocos2d::Node* parent, float x, float top, float font, const std::string& word,
                 const std::string& spoken, std::function<void()> tap = {});
/**
 * The same from a page JSON's `back` object (`{"shown", "word", "spoken"}`, Kotlin `CocosBack`); "‹ MENU" when it is
 * missing, nothing (width 0) when `shown` is false (Back is blocked there).
 */
float backButton(cocos2d::Node* parent, float x, float top, float font, const rapidjson::Value* back,
                 std::function<void()> tap = {});
/** False when the page JSON's `back` says Back is blocked there. */
bool backShown(const rapidjson::Value* back);
/** The page's vertical scroll view (`page-scroll`), keeping the previous page's [offset]. */
cocos2d::ui::ScrollView* scroll(cocos2d::Node* parent, float x, float y, cocos2d::Size viewport, float height,
                                float offset);
/**
 * A lobby's header: the standard back button ([back], the page JSON's `back`; none when it is not shown), the brand
 * (5 taps: System Configuration; the emblem alone when the row is too narrow for the wordmark) and the mode [title], in
 * the 40-point row when it fits, else wrapped on its own lines under it. Returns the header's height.
 */
float joinHeader(cocos2d::Node* parent, float width, float top, float font, const std::string& title,
                 const rapidjson::Value* back);
/** [joinHeader]'s height, measured without drawing it. */
float joinHeaderHeight(float width, float font, const std::string& title, const rapidjson::Value* back);
/** The YOUR HEROES shelf. */
cocos2d::Node* heroShelf(const rapidjson::Value& heroes, float w, float font, cocos2d::ui::ScrollView* previous);
} // namespace kit
} // namespace player
