import type { components } from "@/api/schema";

export type PostMedia = components["schemas"]["PostMedia"];

/** Feed cards and the post page: full width on phones, at most 600 px wide elsewhere. */
export const POST_IMAGE_SIZES = "(max-width: 640px) 100vw, 600px";

/** Instagram's limits for a carousel's box: no taller than 4:5, no wider than 1.91:1. */
const MIN_ASPECT = 4 / 5;
const MAX_ASPECT = 1.91;

/** `srcset` from the processed sizes; undefined until the image is processed. */
export function srcSetOf(media: PostMedia): string | undefined {
  return media.variants.length > 0
    ? media.variants.map((variant) => `${variant.url} ${variant.width}w`).join(", ")
    : undefined;
}

/**
 * CSS aspect-ratio for a carousel, from its first image's stored size (clamped), so the box has
 * its final size before any image loads. Undefined for images processed before sizes were stored.
 */
export function carouselAspectRatio(media: PostMedia[]): string | undefined {
  const first = media[0];
  if (!first?.width || !first.height) {
    return undefined;
  }
  const ratio = Math.min(MAX_ASPECT, Math.max(MIN_ASPECT, first.width / first.height));
  return String(Number(ratio.toFixed(4)));
}
