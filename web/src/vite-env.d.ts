/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** API origin, e.g. https://api.example.com. Defaults to the local API. */
  readonly VITE_API_BASE_URL?: string;
  /** Commit the web build was made from; CI sets it, local builds show "dev". */
  readonly VITE_APP_VERSION?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
