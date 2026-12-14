import { vi } from "vitest";

/** Stand-in for XMLHttpRequest uploads: records the request, reports progress, then answers `status`. */
export class FakeXhr {
  static requests: FakeXhr[] = [];
  static status = 200;

  method = "";
  url = "";
  headers: Record<string, string> = {};
  body: unknown;
  status = 0;
  upload: { onprogress: ((event: ProgressEvent) => void) | null } = { onprogress: null };
  onload: (() => void) | null = null;
  onerror: (() => void) | null = null;

  open(method: string, url: string) {
    this.method = method;
    this.url = url;
  }

  setRequestHeader(name: string, value: string) {
    this.headers[name] = value;
  }

  send(body: unknown) {
    this.body = body;
    FakeXhr.requests.push(this);
    queueMicrotask(() => {
      this.upload.onprogress?.({ lengthComputable: true, loaded: 1, total: 2 } as ProgressEvent);
      this.status = FakeXhr.status;
      this.onload?.();
    });
  }

  static install(status = 200) {
    FakeXhr.requests = [];
    FakeXhr.status = status;
    vi.stubGlobal("XMLHttpRequest", FakeXhr);
  }
}
