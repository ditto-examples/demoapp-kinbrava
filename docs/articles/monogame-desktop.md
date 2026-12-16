# One card cast in SpriteKit, Cocos2d-x, and MonoGame

Tap a card in Kinbrava Mesh and a few things happen on different clocks. The player chooses a target immediately. The host decides whether the player has enough power. A hit might trigger a shield, a damage number, or a knockout. The renderer has to put each effect over the right portrait, even if another message arrives before the animation finishes.

We already had that interaction working in Swift and Kotlin with a C++ renderer on Android. Bringing it to a C# desktop game gave us a practical way to compare three frameworks. We could keep the card, the rules, the pixel art, and even the effect trajectory constant. The interesting variable was the code that puts the result on screen.

![A 2v2 desktop duel laid out like the Swift DuelScene: the Message card, the arena with its name and clock, both opponents with HP and weakness lines, the hand, and the party with the power gauge. Rendered by `--check-duel-look` on macOS.](monogame-duel.png)

## What each renderer owns

| | SpriteKit on Apple | Cocos2d-x on Android | MonoGame on desktop |
| --- | --- | --- | --- |
| How a duel reaches the screen | SwiftUI presents a SpriteKit scene. The scene positions fighter nodes and a pool of effect nodes. | A Cocos scene draws a snapshot from the Kotlin player. C++ widgets and sprites form a node tree. | A C# game reads messages during Update. Draw submits the stage, heroes, hand, and effect primitives to a SpriteBatch. |
| Where a target lives | The scene maps touches and accessibility actions to a fighter slot. | The scene maps the dragged card and release position to a slot. | A pointer position is transformed back into game coordinates. The same rectangles draw the fighters and determine which one receives a click. |
| How the effect code is shared | Swift imports the C header through SwiftPM. | The scene links the C++ module directly. | A source-generated .NET interop binding calls the module's C ABI. |

SpriteKit and Cocos2d-x both let a parent move a group of child nodes. That's convenient when a fighter's portrait, shield, and name should move together. With MonoGame we choose the draw order ourselves. Putting an effect above every portrait amounts to submitting it after the portrait draws. The cost is explicit bookkeeping. We own hit testing, coordinate conversion, resource disposal, and the treatment of keyboard input. Those choices are visible in ordinary C# methods. [SpriteKit scenes](https://developer.apple.com/documentation/spritekit/skscene) · [Cocos2d-x scene graphs](https://docs.cocos2d-x.org/cocos2d-x/v4/en/basic_concepts/scene.html) · [MonoGame's game loop](https://docs.monogame.net/api/Microsoft.Xna.Framework.Game.html)

## A packet you can test without opening a window

A cast is an ordinary generated C# object. A simplified example from the Raid player looks like this.

```csharp
var request = new Envelope {
    Slot = mySlot,
    Cast = new Cast {
        CastId = nextCastId,
        CardId = cardId,
        Target = new Target { MonsterIndex = selectedMonster }
    }
};

byte[] payload = request.ToByteArray();
```

There is no desktop-specific cast format. The C# project points its protobuf compiler at the schema used by Swift and Kotlin. That also gave us a compatibility test before we had a desktop window. The test reads the game's 66 binary fixtures, compares each decoded message with the expected protobuf JSON, and checks that writing it back produces the original bytes. One case distinguishes a door hover over door zero from a hover with no door selected. Those two messages can look identical on a screenshot and mean different things to a host.

For live play we built Ditto's .NET SDK from source. The Raid sends a cast request on a reliable Data Stream. A separate unreliable stream carries fresh world state, including each player's own hand. In the Linux ARM guest we started two isolated peers, discovered a table through its synced document, joined as a Mage, received a private hand, and got a cast result from the authoritative rules. That exercise covered the software path from discovery to combat. We then connected the desktop player to the Swift simulator host and connected a Kotlin/Cocos emulator player to the packaged Linux x64 host. In both directions the host accepted a cast. We also joined a physical iPad running the shipping Swift host from the x64 Steam Linux Runtime. Its host accepted a cast from our C# player. In a separate run the graphical Linux ARM client and two host bots fought the hidden Ditto Office boss on that iPad. All three heroes went down, and the desktop showed the host’s final score of 1,880 points.

![The MonoGame player fighting the Ditto Office boss in a Raid hosted by a physical iPad.](monogame-ipad-raid.png)

## Keep the art and rules you already trust

Our MonoGame build loads the same card PNGs and Pixelify Sans font as the other builds. Point sampling keeps a card's pixel edges crisp when the window scales. We draw in one logical coordinate system and use its inverse for the pointer. Otherwise resizing the window can leave a perfectly drawn card with a clickable area several pixels away. [SpriteBatch](https://docs.monogame.net/api/Microsoft.Xna.Framework.Graphics.SpriteBatch.html)

In a peer duel, the C# client passes a card ID and a timestamp to the C++ combat library and turns the result into a protobuf message. The Apple and Android clients use that same hero implementation. The tournament host also uses a C++ match room for damage, shields, partner revives and the final result. The same boundary works for a co-op Raid. C# receives a cast over Ditto, passes the seat and card to the native room, and sends the resulting state back through the generated protobuf types. A bot can take the seat of a human player without changing that path. We exercised Raid, 1v1 and 2v2 with the packaged C# executable and the native libraries. Two C# peers also finished an Arena duel over Ditto and saved their prize records.

One parity test caught a mistake at that boundary. Divine Shield costs three power in a peer duel and four in a 2v2 tournament. The desktop bot originally read the base card catalog, so it could choose a shield at three power and have its cast rejected by the tournament host. The C# adapter now asks the C++ engine for the bot for that match format. We can test both power levels without opening a window or drawing a card.

## Why choose C# here?

For a .NET team, a renderer, a protobuf client, and a native SDK can live in one familiar project. We can use the same debugger for a missing cast result and an incorrect target rectangle. We can also exercise the network executable without creating an OpenGL context, then use exactly the same assemblies in the graphical game. MonoGame leaves us in control of that boundary.

Choosing C# 15 and choosing a runtime turned out to be separate shipping decisions. We built with the .NET 11 SDK. Repeated four-fighter tournaments under x64 emulation intermittently crashed inside the .NET 11 async runtime, including on 11.0.1. Targeting the .NET 10 LTS runtime with the same C# compiler passed five consecutive tournaments and a full Arena match there. That observation is specific to our test environment. We kept the passing runtime in the desktop packages.

The platform work is still real. A self-contained .NET publish includes the managed runtime. The Ditto library, C++ rules and effects, SDL, and audio backend each need the correct operating system and architecture. Linux ARM under Apple virtualization let us run the game and inspect real frames early. When we launched from a read-only install in the Steam runtime, we caught a first-run bug. A missing user-data directory had made the profile path relative to the executable. The fix was a single .NET folder-creation option. We also exercised discovery, combat, prize claims and tournament play in Valve’s x64 Steam Linux Runtime 4 under emulation. The Windows package still needs its first run on a Windows PC, and testing through the Steam client and on a physical GPU remains ahead. [Valve’s Steam Runtime](https://github.com/ValveSoftware/steam-runtime)
