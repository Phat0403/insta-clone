import type { ButtonHTMLAttributes } from "react";

/**
 * A control for an Instagram feature this app does not have yet: it looks live but does nothing,
 * sends nothing and does not navigate. Assistive technology hears it as unavailable; sighted users
 * get a "Coming soon" hint on hover.
 */
export function InertButton(
  props: Omit<ButtonHTMLAttributes<HTMLButtonElement>, "onClick" | "type" | "disabled">,
) {
  return <button {...props} type="button" aria-disabled="true" title="Coming soon" />;
}
