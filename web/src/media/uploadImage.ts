import { apiFetch, jsonBody, readJson } from "@/api/client";
import type { components } from "@/api/schema";

export type Media = components["schemas"]["Media"];
export type UploadUrlResponse = components["schemas"]["UploadUrlResponse"];

export const ALLOWED_IMAGE_TYPES = ["image/jpeg", "image/png", "image/webp"] as const;
export const MAX_IMAGE_BYTES = 20 * 1024 * 1024;

/** Upload failures the UI can show as they are. */
export class UploadError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "UploadError";
  }
}

/** Post images stay private until processed; avatars are served as uploaded. */
export type UploadPurpose = "post" | "avatar";

/**
 * Uploads one image straight to object storage: ask the API for a presigned URL, PUT the file
 * there (XMLHttpRequest, because fetch cannot report upload progress), then confirm.
 * The server checks the same limits; checking here first just saves a round trip.
 */
export async function uploadImage(
  file: File,
  purpose: UploadPurpose,
  onProgress?: (fraction: number) => void,
): Promise<Media> {
  if (!(ALLOWED_IMAGE_TYPES as readonly string[]).includes(file.type)) {
    throw new UploadError("Choose a JPEG, PNG or WebP image.");
  }
  if (file.size < 1 || file.size > MAX_IMAGE_BYTES) {
    throw new UploadError("Images can be at most 20 MB.");
  }

  const ticket = await readJson<UploadUrlResponse>(
    await apiFetch(
      "/api/v1/media/upload-urls",
      jsonBody({ contentType: file.type, sizeBytes: file.size, purpose }),
    ),
  );
  await put(ticket, file, onProgress);
  return readJson<Media>(
    await apiFetch(`/api/v1/media/${encodeURIComponent(ticket.mediaId)}/confirm`, {
      method: "POST",
    }),
  );
}

function put(
  ticket: UploadUrlResponse,
  file: File,
  onProgress?: (fraction: number) => void,
): Promise<void> {
  const { promise, resolve, reject } = Promise.withResolvers<void>();
  const xhr = new XMLHttpRequest();
  xhr.open(ticket.method, ticket.uploadUrl);
  for (const [name, value] of Object.entries(ticket.headers)) {
    // The browser sets Content-Length itself and refuses to let scripts set it.
    if (name.toLowerCase() !== "content-length") {
      xhr.setRequestHeader(name, value);
    }
  }
  xhr.upload.onprogress = (event) => {
    if (event.lengthComputable) {
      onProgress?.(event.loaded / event.total);
    }
  };
  xhr.onload = () =>
    xhr.status >= 200 && xhr.status < 300
      ? resolve()
      : reject(new UploadError("The upload was refused. Try again."));
  xhr.onerror = () =>
    reject(new UploadError("The upload failed. Check your connection and try again."));
  xhr.send(file);
  return promise;
}
