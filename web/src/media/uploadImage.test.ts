import { beforeEach, describe, expect, it } from "vitest";
import { ApiError } from "@/api/client";
import { fakeApi, json } from "@/test/fakeApi";
import { FakeXhr } from "@/test/fakeXhr";
import { UploadError, uploadImage } from "./uploadImage";

const ticket = {
  mediaId: "42",
  uploadUrl: "http://storage.test/bucket/originals/42?X-Amz-Signature=abc",
  method: "PUT",
  headers: {
    "Content-Type": "image/jpeg",
    "Content-Length": "3",
    "Cache-Control": "public, max-age=31536000, immutable",
  },
  expiresAt: "2026-12-14T10:00:00Z",
};
const uploaded = {
  id: "42",
  status: "UPLOADED",
  contentType: "image/jpeg",
  sizeBytes: 3,
  url: "http://img.test/originals/42",
};

function jpeg(size = 3) {
  return new File([new Uint8Array(size)], "me.jpg", { type: "image/jpeg" });
}

describe("uploadImage", () => {
  beforeEach(() => FakeXhr.install());

  it("asks for a URL, uploads with the signed headers while reporting progress, then confirms", async () => {
    const fetchMock = fakeApi({
      "POST /api/v1/media/upload-urls": (init) => {
        expect(JSON.parse(String(init?.body))).toEqual({
          contentType: "image/jpeg",
          sizeBytes: 3,
          purpose: "post",
        });
        return json(201, ticket);
      },
      "POST /api/v1/media/42/confirm": () => json(200, uploaded),
    });
    const progress: number[] = [];

    const media = await uploadImage(jpeg(), "post", (fraction) => progress.push(fraction));

    expect(media).toEqual(uploaded);
    const put = FakeXhr.requests[0]!;
    expect(put.method).toBe("PUT");
    expect(put.url).toBe(ticket.uploadUrl);
    expect(put.headers).toEqual({
      "Content-Type": "image/jpeg",
      "Cache-Control": "public, max-age=31536000, immutable",
    });
    expect(progress).toEqual([0.5]);
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it("rejects unsupported types and oversized files before contacting the server", async () => {
    const fetchMock = fakeApi({});

    await expect(
      uploadImage(new File(["gif"], "a.gif", { type: "image/gif" }), "post"),
    ).rejects.toThrow(UploadError);
    await expect(uploadImage(jpeg(20 * 1024 * 1024 + 1), "post")).rejects.toThrow("at most 20 MB");
    expect(fetchMock).not.toHaveBeenCalled();
    expect(FakeXhr.requests).toHaveLength(0);
  });

  it("fails when storage refuses the upload", async () => {
    FakeXhr.install(403);
    fakeApi({ "POST /api/v1/media/upload-urls": () => json(201, ticket) });

    await expect(uploadImage(jpeg(), "post")).rejects.toThrow("The upload was refused");
  });

  it("surfaces a failed confirmation as an API error", async () => {
    fakeApi({
      "POST /api/v1/media/upload-urls": () => json(201, ticket),
      "POST /api/v1/media/42/confirm": () =>
        json(422, {
          type: "/problems/upload-mismatch",
          title: "Upload does not match",
          status: 422,
          detail: "Mismatch.",
        }),
    });

    const failure = uploadImage(jpeg(), "avatar");

    await expect(failure).rejects.toBeInstanceOf(ApiError);
    await expect(failure).rejects.toThrow("Mismatch.");
  });
});
