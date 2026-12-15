/**
 * Google Identity Services (GIS): the script that renders Google's sign-in button and hands back
 * an ID token (`credential`) for the API to verify. Loaded only on the login and sign-up pages,
 * and only when the build has a client ID.
 */

export interface GoogleCredentialResponse {
  credential: string;
}

export interface GoogleButtonOptions {
  type: "standard" | "icon";
  theme: "outline" | "filled_blue" | "filled_black";
  size: "large" | "medium" | "small";
  text: "signin_with" | "signup_with" | "continue_with" | "signin";
  shape: "rectangular" | "pill" | "circle" | "square";
  logo_alignment: "left" | "center";
  width: number;
  /** Button language; without it Google follows the browser or account language. */
  locale?: string;
}

export interface GoogleAccountsId {
  initialize(config: {
    client_id: string;
    callback: (response: GoogleCredentialResponse) => void;
    ux_mode: "popup" | "redirect";
  }): void;
  renderButton(parent: HTMLElement, options: GoogleButtonOptions): void;
}

declare global {
  interface Window {
    google?: { accounts?: { id?: GoogleAccountsId } };
  }
}

const SCRIPT_URL = "https://accounts.google.com/gsi/client";

/** The configured OAuth Web client ID, or undefined when Google sign-in is not set up. */
export function googleClientId(): string | undefined {
  return import.meta.env.VITE_GOOGLE_CLIENT_ID?.trim() || undefined;
}

let loading: Promise<GoogleAccountsId> | null = null;

/** Adds the GIS script once per page load; a failed load can be retried by the next caller. */
export function loadGoogleIdentity(): Promise<GoogleAccountsId> {
  const loaded = window.google?.accounts?.id;
  if (loaded) {
    return Promise.resolve(loaded);
  }
  if (loading) {
    return loading;
  }
  const { promise, resolve, reject } = Promise.withResolvers<GoogleAccountsId>();
  const script = document.createElement("script");
  script.src = SCRIPT_URL;
  script.async = true;
  script.onload = () => {
    const id = window.google?.accounts?.id;
    if (id) {
      resolve(id);
    } else {
      reject(new Error("Google sign-in did not start"));
    }
  };
  script.onerror = () => {
    script.remove();
    loading = null;
    reject(new Error("Could not load Google sign-in"));
  };
  document.head.appendChild(script);
  loading = promise;
  return promise;
}
