import { useEffect, useRef } from "react";
import { googleClientId, loadGoogleIdentity } from "@/auth/googleIdentity";
import { InertButton } from "@/components/InertButton";

/** Fits Google's button inside the 350 px auth card (its padding leaves 270 px). */
const BUTTON_WIDTH = 268;

/**
 * Google's own sign-in button (rendered by Google Identity Services into a container), which
 * opens Google's account chooser in a popup and passes the resulting ID token to `onCredential`.
 * Without a configured client ID it is an inert "Continue with Google" button and nothing is
 * loaded from Google.
 */
export function GoogleSignInButton({
  text,
  onCredential,
  onError,
}: {
  text: "continue_with" | "signup_with";
  onCredential: (credential: string) => void;
  onError: (message: string) => void;
}) {
  const clientId = googleClientId();
  const container = useRef<HTMLDivElement>(null);
  // Google keeps the callback from initialize(); route it to the latest handlers.
  const handlers = useRef({ onCredential, onError });
  useEffect(() => {
    handlers.current = { onCredential, onError };
  });

  useEffect(() => {
    if (!clientId) {
      return;
    }
    let cancelled = false;
    loadGoogleIdentity().then(
      (id) => {
        const parent = container.current;
        if (cancelled || !parent) {
          return;
        }
        id.initialize({
          client_id: clientId,
          callback: (response) => handlers.current.onCredential(response.credential),
          ux_mode: "popup",
        });
        parent.replaceChildren();
        id.renderButton(parent, {
          type: "standard",
          theme: document.documentElement.classList.contains("dark") ? "filled_black" : "outline",
          size: "large",
          text,
          shape: "rectangular",
          logo_alignment: "center",
          width: BUTTON_WIDTH,
          // The rest of the app is in English.
          locale: "en",
        });
      },
      (error: unknown) => {
        if (!cancelled) {
          handlers.current.onError(
            error instanceof Error ? error.message : "Could not load Google sign-in",
          );
        }
      },
    );
    return () => {
      cancelled = true;
    };
  }, [clientId, text]);

  if (!clientId) {
    return (
      <InertButton className="flex h-10 w-full items-center justify-center gap-2 rounded-md border border-border text-sm font-semibold text-foreground">
        <GoogleIcon />
        Continue with Google
      </InertButton>
    );
  }
  return <div ref={container} className="flex h-10 w-full justify-center" />;
}

/** Google's multi-colour "G" mark. */
function GoogleIcon() {
  return (
    <svg viewBox="0 0 48 48" className="h-[18px] w-[18px] shrink-0" aria-hidden="true">
      <path
        fill="#EA4335"
        d="M24 9.5c3.54 0 6.71 1.22 9.21 3.6l6.85-6.85C35.9 2.38 30.47 0 24 0 14.62 0 6.51 5.38 2.56 13.22l7.98 6.19C12.43 13.72 17.74 9.5 24 9.5z"
      />
      <path
        fill="#4285F4"
        d="M46.98 24.55c0-1.57-.15-3.09-.38-4.55H24v9.02h12.94c-.58 2.96-2.26 5.48-4.78 7.18l7.73 6c4.51-4.18 7.09-10.36 7.09-17.65z"
      />
      <path
        fill="#FBBC05"
        d="M10.53 28.59c-.48-1.45-.76-2.99-.76-4.59s.27-3.14.76-4.59l-7.98-6.19C.92 16.46 0 20.12 0 24c0 3.88.92 7.54 2.56 10.78l7.97-6.19z"
      />
      <path
        fill="#34A853"
        d="M24 48c6.48 0 11.93-2.13 15.89-5.81l-7.73-6c-2.15 1.45-4.92 2.3-8.16 2.3-6.26 0-11.57-4.22-13.47-9.91l-7.98 6.19C6.51 42.62 14.62 48 24 48z"
      />
    </svg>
  );
}
