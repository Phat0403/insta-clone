import { afterEach, describe, expect, it, vi } from "vitest";
import { applyStoredTheme, currentTheme, toggleTheme } from "./theme";

/** Pretends the operating system prefers dark (or light) colours. */
function systemPrefersDark(dark: boolean) {
  vi.stubGlobal(
    "matchMedia",
    vi.fn((query: string) => ({ matches: dark && query === "(prefers-color-scheme: dark)" })),
  );
}

const isDark = () => document.documentElement.classList.contains("dark");

describe("theme", () => {
  afterEach(() => {
    localStorage.clear();
    document.documentElement.classList.remove("dark");
  });

  it("applies the saved choice over the system preference", () => {
    systemPrefersDark(false);
    localStorage.setItem("theme", "dark");

    applyStoredTheme();

    expect(currentTheme()).toBe("dark");
    expect(isDark()).toBe(true);
  });

  it("follows the system preference without a saved choice", () => {
    systemPrefersDark(true);
    applyStoredTheme();
    expect(isDark()).toBe(true);

    systemPrefersDark(false);
    applyStoredTheme();
    expect(isDark()).toBe(false);
  });

  it("ignores an unknown saved value", () => {
    systemPrefersDark(true);
    localStorage.setItem("theme", "sepia");

    expect(currentTheme()).toBe("dark");
  });

  it("toggles to the other theme and remembers it", () => {
    systemPrefersDark(false);

    expect(toggleTheme()).toBe("dark");
    expect(localStorage.getItem("theme")).toBe("dark");
    expect(isDark()).toBe(true);

    expect(toggleTheme()).toBe("light");
    expect(localStorage.getItem("theme")).toBe("light");
    expect(isDark()).toBe(false);
  });
});
