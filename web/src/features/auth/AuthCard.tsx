// Originally ported from vibeX src/pages/Auth.tsx (MIT, see THIRD_PARTY_NOTICES.md), split into
// separate login and sign-up pages and restyled as Instagram's web login cards.
import { useState, type ComponentProps, type ReactNode } from "react";
import { InertButton } from "@/components/InertButton";
import { Wordmark } from "@/components/Wordmark";
import { cn } from "@/lib/utils";

/**
 * Instagram's signed-out layout: the main box with the wordmark, a second box that switches
 * between log in and sign up, the app badges and the footer. `phone` adds the decorative phone
 * frame to the left on wide screens (the login page has it, sign-up does not).
 */
export function AuthCard({
  children,
  footer,
  phone = false,
}: {
  children: ReactNode;
  footer: ReactNode;
  phone?: boolean;
}) {
  return (
    <div className="flex min-h-screen flex-col bg-background">
      <main className="flex flex-1 items-center justify-center gap-8 py-8 sm:px-4">
        {phone && <PhoneMock />}
        <div className="flex w-full max-w-[350px] animate-fade-in flex-col gap-2.5">
          <section className="flex flex-col items-center px-10 pb-5 pt-9 sm:border sm:border-border">
            <h1 className="mb-3">
              <Wordmark className="text-5xl" />
            </h1>
            {children}
          </section>
          <div className="px-10 py-5 text-center text-sm sm:border sm:border-border">{footer}</div>
          <GetTheApp />
        </div>
      </main>
      <AuthFooter />
    </div>
  );
}

/**
 * Compact input with the label inside the box: it sits where the text goes while the field is
 * empty and shrinks to the top once the field is focused or filled. Password fields get
 * Instagram's "Show"/"Hide" toggle once something is typed.
 */
export function FloatingField({
  id,
  label,
  error,
  type = "text",
  className,
  ...props
}: { id: string; label: string; error?: string } & Omit<
  ComponentProps<"input">,
  "id" | "placeholder"
>) {
  const [revealed, setRevealed] = useState(false);
  const isPassword = type === "password";
  const hasValue = typeof props.value === "string" && props.value.length > 0;
  return (
    <div className={className}>
      <div
        className={cn(
          "relative flex h-9 items-center rounded-sm border bg-muted text-foreground focus-within:border-muted-foreground/60",
          error ? "border-destructive" : "border-border",
        )}
      >
        <input
          id={id}
          type={isPassword && revealed ? "text" : type}
          placeholder=" "
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? `${id}-error` : undefined}
          className="peer h-full w-full min-w-0 bg-transparent pb-0.5 pl-2 pr-2 pt-3.5 text-xs outline-none placeholder-shown:py-[9px] focus:pb-0.5 focus:pt-3.5 disabled:opacity-60"
          {...props}
        />
        <label
          htmlFor={id}
          className="pointer-events-none absolute inset-y-0 left-2 right-2 flex origin-left -translate-y-[9px] scale-[0.83] items-center truncate text-xs text-muted-foreground transition-transform duration-100 ease-out peer-placeholder-shown:translate-y-0 peer-placeholder-shown:scale-100 peer-focus:-translate-y-[9px] peer-focus:scale-[0.83]"
        >
          {label}
        </label>
        {isPassword && hasValue && (
          <button
            type="button"
            onClick={() => setRevealed((shown) => !shown)}
            disabled={props.disabled}
            className="shrink-0 px-2 text-sm font-semibold text-foreground hover:opacity-60"
          >
            {revealed ? "Hide" : "Show"}
          </button>
        )}
      </div>
      <FieldMessage id={`${id}-error`} message={error} />
    </div>
  );
}

export function FieldMessage({ id, message }: { id: string; message?: string }) {
  return message ? (
    <p id={id} className="text-xs text-destructive">
      {message}
    </p>
  ) : null;
}

export function OrDivider() {
  return (
    <div className="my-4 flex w-full items-center gap-4 text-[13px] font-semibold text-muted-foreground">
      <span className="h-px flex-1 bg-border" />
      OR
      <span className="h-px flex-1 bg-border" />
    </div>
  );
}

/** A plain round "f" mark (not Facebook's artwork); `inverted` draws it white for blue buttons. */
export function FacebookIcon({ inverted = false }: { inverted?: boolean }) {
  return (
    <svg viewBox="0 0 24 24" className="h-5 w-5 shrink-0" aria-hidden="true">
      <circle cx="12" cy="12" r="12" fill={inverted ? "#fff" : "#0866ff"} />
      <path
        d="M13.4 21.9v-7.6h2.6l.4-3h-3V9.4c0-.9.2-1.5 1.5-1.5h1.6V5.2a21 21 0 0 0-2.3-.1c-2.3 0-3.9 1.4-3.9 4v2.2H7.7v3h2.6v7.6"
        fill={inverted ? "#0095f6" : "#fff"}
      />
    </svg>
  );
}

function GetTheApp() {
  return (
    <div className="flex flex-col items-center gap-4 pt-2 text-sm">
      <p>Get the app.</p>
      <div className="flex gap-2">
        <StoreBadge kicker="GET IT ON" store="Google Play" />
        <StoreBadge kicker="Get it from" store="Microsoft" />
      </div>
    </div>
  );
}

function StoreBadge({ kicker, store }: { kicker: string; store: string }) {
  return (
    <InertButton className="flex h-10 w-[134px] flex-col items-start justify-center rounded-md border border-neutral-500 bg-black px-3 text-left leading-none text-white">
      <span className="text-[9px] uppercase tracking-wide">{kicker}</span>
      <span className="text-base font-semibold">{store}</span>
    </InertButton>
  );
}

const FOOTER_LINKS = [
  "About",
  "Blog",
  "Jobs",
  "Help",
  "API",
  "Privacy",
  "Terms",
  "Locations",
  "Popular",
  "Instaclone Lite",
  "Contact Uploading & Non-Users",
];

function AuthFooter() {
  return (
    <footer className="flex flex-col items-center gap-3 px-4 pb-14 pt-6 text-xs text-muted-foreground">
      <ul className="flex flex-wrap justify-center gap-x-4 gap-y-2">
        {FOOTER_LINKS.map((name) => (
          <li key={name}>
            <InertButton className="hover:underline">{name}</InertButton>
          </li>
        ))}
      </ul>
      <p>© 2026 Instaclone</p>
    </footer>
  );
}

/** A phone outline with a tiny static feed in it: pure decoration, hidden from assistive tech. */
function PhoneMock() {
  return (
    <div aria-hidden="true" className="hidden shrink-0 lg:block">
      <div className="relative h-[540px] w-[264px] rounded-[2.5rem] border-[10px] border-neutral-900 bg-background shadow-xl dark:border-neutral-700">
        <span className="absolute left-1/2 top-2 h-4 w-20 -translate-x-1/2 rounded-full bg-neutral-900 dark:bg-neutral-700" />
        <div className="flex h-full flex-col overflow-hidden rounded-[1.9rem] pt-8">
          <div className="flex items-center justify-between px-3 pb-2">
            <Wordmark className="text-xl" />
            <span className="flex gap-2">
              <span className="h-3.5 w-3.5 rounded-full border-2 border-foreground/80" />
              <span className="h-3.5 w-3.5 rounded-full border-2 border-foreground/80" />
            </span>
          </div>
          <div className="flex gap-2.5 border-b border-border px-3 pb-2.5">
            {[0, 1, 2, 3, 4].map((i) => (
              <span key={i} className="flex flex-col items-center gap-1">
                <span className="rounded-full bg-brand p-[2px]">
                  <span className="block rounded-full bg-background p-[2px]">
                    <span className="block h-9 w-9 rounded-full bg-secondary" />
                  </span>
                </span>
                <span className="h-1 w-8 rounded-full bg-secondary" />
              </span>
            ))}
          </div>
          <div className="flex items-center gap-2 px-3 py-2">
            <span className="h-6 w-6 rounded-full bg-brand" />
            <span className="h-2 w-20 rounded-full bg-secondary" />
          </div>
          <div className="aspect-square w-full bg-gradient-to-br from-amber-200 via-rose-300 to-fuchsia-400 dark:from-amber-700 dark:via-rose-700 dark:to-fuchsia-800" />
          <div className="flex gap-2.5 px-3 py-2">
            {[0, 1, 2].map((i) => (
              <span key={i} className="h-4 w-4 rounded-full border-2 border-foreground/80" />
            ))}
          </div>
          <div className="space-y-1.5 px-3">
            <span className="block h-2 w-16 rounded-full bg-secondary" />
            <span className="block h-2 w-40 rounded-full bg-secondary" />
            <span className="block h-2 w-28 rounded-full bg-secondary" />
          </div>
          <div className="mt-auto flex justify-around border-t border-border py-3">
            {[0, 1, 2, 3, 4].map((i) => (
              <span key={i} className="h-4 w-4 rounded-md border-2 border-foreground/80" />
            ))}
          </div>
        </div>
      </div>
    </div>
  );
}
