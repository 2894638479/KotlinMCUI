package io.github.u2894638479.kotlinmcui.image

import io.github.u2894638479.kotlinmcui.math.Measure
import io.github.u2894638479.kotlinmcui.math.px

/**
 * A reference to an image: where it comes from, and how big it is.
 *
 * [source] is `null` for [empty] - there is no image to draw. A holder is also [empty] while the pixels
 * of a [ImageSource.LocalFile] or [ImageSource.Remote] are still on their way. Both cases draw nothing:
 * they are not yet a confirmed missing resource. Once a backend can confirm that a non-empty holder's
 * identifier is invalid, the resource is missing, its source is unsupported, or loading failed, it uses
 * its missing-texture resource through the same geometry, UV and tint; it can also replace the holder
 * with an explicit placeholder resource. A textured draw never falls back to an untextured one. Loading,
 * readiness and failure memory stay inside the backend.
 *
 * ### Sizing
 * [width] and [height] should be the image's own dimensions in pixels, and must be finite and positive
 * for a textured draw. If the actual texture size is unknown (e.g. resource packs may use 16×16,
 * 64×64, or higher), it is sufficient to provide the correct **aspect ratio** — the framework scales
 * images similarly to Minecraft's item/block textures.
 *
 * A local or remote holder learns its size only after the pixels arrive, so it is [empty] until then.
 */
data class ImageHolder(
    /** Where the pixels come from; `null` when there is no image. */
    val source: ImageSource?,
    /** The image width in pixels, or a proportional value for aspect ratio. */
    val width: Measure,
    /** The image height in pixels, or a proportional value for aspect ratio. */
    val height: Measure
) {
    /** Nothing to draw: no image at all, or one that has not arrived yet. */
    val isEmpty get() = source == null

    companion object {
        /** A sentinel representing no image. */
        val empty = ImageHolder(null,0.px,0.px)
    }
}
