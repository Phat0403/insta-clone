import { vi } from "vitest";

/** jsdom has no IntersectionObserver; this one lets a test decide when the sentinel is visible. */
export class TestIntersectionObserver {
  static instances: TestIntersectionObserver[] = [];

  constructor(private readonly callback: IntersectionObserverCallback) {
    TestIntersectionObserver.instances.push(this);
  }

  observe() {}
  disconnect() {}

  reveal() {
    this.callback(
      [{ isIntersecting: true } as IntersectionObserverEntry],
      this as unknown as IntersectionObserver,
    );
  }

  static install() {
    TestIntersectionObserver.instances = [];
    vi.stubGlobal("IntersectionObserver", TestIntersectionObserver);
  }
}
