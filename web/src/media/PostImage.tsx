import { decode } from "blurhash";
import { useEffect, useRef, useState } from "react";
import { cn } from "@/lib/utils";
import { POST_IMAGE_SIZES, srcSetOf, type PostMedia } from "./imageSizing";

/**
 * One post image filling its (already sized) parent: the blurhash placeholder until the image
 * has loaded, then the image fading in. The browser picks the variant from `srcset` and `sizes`.
 */
export function PostImage({
  media,
  alt,
  sizes = POST_IMAGE_SIZES,
  className,
}: {
  media: PostMedia;
  alt: string;
  sizes?: string;
  className?: string;
}) {
  const [loaded, setLoaded] = useState(false);
  const image = useRef<HTMLImageElement>(null);

  useEffect(() => {
    // A cached image can finish before React attaches onLoad.
    if (image.current?.complete && image.current.naturalWidth > 0) {
      setLoaded(true);
    }
  }, [media.url]);

  return (
    <div className={cn("relative h-full w-full overflow-hidden bg-muted", className)}>
      {media.blurhash && !loaded && (
        <BlurhashCanvas hash={media.blurhash} className="absolute inset-0 h-full w-full" />
      )}
      {media.url && (
        <img
          ref={image}
          src={media.url}
          srcSet={srcSetOf(media)}
          sizes={media.variants.length > 0 ? sizes : undefined}
          alt={alt}
          loading="lazy"
          decoding="async"
          onLoad={() => setLoaded(true)}
          className={cn(
            "absolute inset-0 h-full w-full object-cover transition-opacity duration-300",
            loaded ? "opacity-100" : "opacity-0",
          )}
        />
      )}
    </div>
  );
}

const BLURHASH_PIXELS = 32;

/** The blurhash decoded into a tiny canvas that CSS stretches (the blur comes for free). */
export function BlurhashCanvas({ hash, className }: { hash: string; className?: string }) {
  const canvas = useRef<HTMLCanvasElement>(null);

  useEffect(() => {
    const context = canvas.current?.getContext("2d");
    if (!context) {
      return;
    }
    const pixels = decode(hash, BLURHASH_PIXELS, BLURHASH_PIXELS);
    const data = context.createImageData(BLURHASH_PIXELS, BLURHASH_PIXELS);
    data.data.set(pixels);
    context.putImageData(data, 0, 0);
  }, [hash]);

  return (
    <canvas
      ref={canvas}
      width={BLURHASH_PIXELS}
      height={BLURHASH_PIXELS}
      aria-hidden="true"
      data-testid="blurhash"
      className={className}
    />
  );
}
