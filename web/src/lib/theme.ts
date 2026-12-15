/** Light/dark appearance: a saved choice, else the operating system's colour scheme. */
export type Theme = "light" | "dark";

const STORAGE_KEY = "theme";

function storedTheme(): Theme | null {
  const value = localStorage.getItem(STORAGE_KEY);
  return value === "light" || value === "dark" ? value : null;
}

export function currentTheme(): Theme {
  return (
    storedTheme() ?? (window.matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light")
  );
}

function apply(theme: Theme) {
  document.documentElement.classList.toggle("dark", theme === "dark");
}

/** Called once before the first render, so the page never flashes the other theme. */
export function applyStoredTheme() {
  apply(currentTheme());
}

/** Switches to the other theme and remembers the choice on this browser. */
export function toggleTheme(): Theme {
  const next: Theme = currentTheme() === "dark" ? "light" : "dark";
  localStorage.setItem(STORAGE_KEY, next);
  apply(next);
  return next;
}
