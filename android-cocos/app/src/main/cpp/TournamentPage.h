#pragma once
#include "cocos2d.h"
#include "json/document.h"
#include "ui/UIScrollView.h"
#include <string>

namespace player {
/**
 * The PvP Tournament page (CocosTournamentScreen.kt builds `tournament`: `view`, `back`, `blocks`): the lobby header, then
 * one stacked column of blocks in a scroll view.
 */
void tournamentPage(cocos2d::Node* page, const rapidjson::Value& tournament, const std::string& title, float x, float y,
                    float w, float h, float font, float density, float offset, cocos2d::ui::ScrollView* previousStrip);
/**
 * Task 5: one TourneyActionButton (the page's `button` block: `text action icon tint enabled`) [w] wide with its top at
 * [top], in dp under [parent]; returns its height. The watched duel's STOP WATCHING (ArenaShellScene).
 */
float tournamentActionButton(cocos2d::Node* parent, const rapidjson::Value& button, float w, float top, float font);
} // namespace player
