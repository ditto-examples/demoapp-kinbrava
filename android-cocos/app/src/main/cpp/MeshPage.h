#pragma once

#include "cocos2d.h"
#include "ui/CocosGUI.h"
#include "ui/UIEditBox/UIEditBox.h"
#include "json/document.h"
#include "SmoothInk.h"
#include <map>

class MeshPage final : public cocos2d::Node, private cocos2d::ui::EditBoxDelegate {
  public:
    CREATE_FUNC(MeshPage);
    cocos2d::Node* accessibleRoot() {
        if (auto detail = overlay->getChildByName("mesh-detail"))
            return detail;
        return this;
    }
    bool init() override;
    void apply(const rapidjson::Document& data);
    void update(float dt) override;

  private:
    struct Peer {
        cocos2d::Node* node = nullptr;
        std::string appearance, kind, title, art, frame;
        bool local = false;
        cocos2d::Vec2 layout, target;
        cocos2d::Size hitSize;
        bool pinned = false, active = true, leaving = false;
        int opacity = -1;
    };
    struct Link {
        std::string id, from, to;
        cocos2d::Color4F color;
        std::vector<float> dash;
        float offset, targetAlpha, fadeRate;
        bool arc, cloud = false;
    };
    struct Finger {
        cocos2d::Vec2 start, last;
    };
    cocos2d::ui::Layout* canvas = nullptr;
    cocos2d::Node *world = nullptr, *header = nullptr, *overlay = nullptr;
    SmoothInk *lines = nullptr, *motes = nullptr;
    cocos2d::ui::EditBox* search = nullptr;
    cocos2d::Label *zoomText = nullptr, *countText = nullptr;
    std::map<std::string, cocos2d::ui::ScrollView*> lists;
    std::map<std::string, Peer> peers;
    std::vector<Link> links;
    std::map<int, Finger> fingers;
    cocos2d::Size view;
    cocos2d::Vec2 pan, beforePan;
    float density = 1, font = 1, zoom = 1, peerZoom = 1, linePixel = 0, beforeZoom = 1, motion = 0, idle = 0, moteTime = 0;
    bool autoFit = true, beforeAutoFit = true, moved = false, multi = false;
    bool effects = true, reduced = false, dirtyLines = true, editing = false;
    int resetRevision = -1;
    std::string focus, grabbed, chromeKey, linkKey, shownDetail;
    std::string backWord = "MENU", backSpoken = "Back to the menu";

    void editBoxEditingDidBegin(cocos2d::ui::EditBox*) override {
        editing = true;
    }
    void editBoxTextChanged(cocos2d::ui::EditBox*, const std::string& text) override;
    void editBoxReturn(cocos2d::ui::EditBox*) override;
    void editBoxEditingDidEndWithAction(cocos2d::ui::EditBox*,
                                        cocos2d::ui::EditBoxDelegate::EditBoxEndAction) override;
    void installGestures();
    void rebuildHeader();
    void rebuildOverlay(const rapidjson::Document& data, bool resized);
    void stylePeer(Peer& peer);
    void sharpen();
    void fit(bool animate);
    void camera(bool animate);
    void zoomAt(float factor, cocos2d::Vec2 from, cocos2d::Vec2 to);
    std::string hitPeer(cocos2d::Vec2 at) const;
    void drawEdges();
    void drawMotes();
};
