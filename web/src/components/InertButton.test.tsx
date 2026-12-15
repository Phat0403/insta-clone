import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { InertButton } from "./InertButton";

describe("InertButton", () => {
  it("does nothing when clicked and tells users it is unavailable", async () => {
    const onSubmit = vi.fn((event: SubmitEvent) => event.preventDefault());
    const fetchMock = vi.fn<typeof fetch>();
    vi.stubGlobal("fetch", fetchMock);
    render(
      <form onSubmit={(event) => onSubmit(event.nativeEvent as SubmitEvent)}>
        <InertButton aria-label="Share">share</InertButton>
      </form>,
    );

    const button = screen.getByRole("button", { name: "Share" });
    await userEvent.click(button);

    expect(onSubmit).not.toHaveBeenCalled();
    expect(fetchMock).not.toHaveBeenCalled();
    expect(button).toHaveAttribute("aria-disabled", "true");
    expect(button).toHaveAttribute("title", "Coming soon");
    expect(button).toBeEnabled();
  });
});
