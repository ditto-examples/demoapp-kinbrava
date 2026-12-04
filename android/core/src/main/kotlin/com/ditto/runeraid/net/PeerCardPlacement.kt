package com.ditto.runeraid.net

/** Top-left corner of a detail card, in viewport pixels. */
data class CardPlacement(val x: Float, val y: Float)

/**
 * Where to put an expanded peer card: **centred in the viewport**.
 *
 * Pure, no Compose types, so it is unit-testable on the JVM like the layout engine.
 * A card larger than the viewport pins to the margin and is expected to scroll rather
 * than overflow.
 */
fun centreDetailCard(
    cardWidthPx: Float,
    cardHeightPx: Float,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    marginPx: Float,
): CardPlacement = CardPlacement(
    x = centre(cardWidthPx, viewportWidthPx, marginPx),
    y = centre(cardHeightPx, viewportHeightPx, marginPx),
)

private fun centre(size: Float, extent: Float, margin: Float): Float =
    ((extent - size) * 0.5f).coerceAtLeast(margin)

/**
 * True when [pointX], [pointY] land on a card placed at [placement].
 */
fun cardContains(
    pointX: Float,
    pointY: Float,
    placement: CardPlacement,
    cardWidthPx: Float,
    cardHeightPx: Float,
): Boolean = pointX >= placement.x &&
    pointX <= placement.x + cardWidthPx &&
    pointY >= placement.y &&
    pointY <= placement.y + cardHeightPx
