import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { StatusPage } from "./StatusPage";

function renderPage() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <StatusPage />
    </QueryClientProvider>,
  );
}

function jsonResponse(status: number, body: unknown) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

describe("StatusPage", () => {
  const fetchMock = vi.fn<typeof fetch>();

  beforeEach(() => {
    vi.stubGlobal("fetch", fetchMock);
  });

  it("shows the API as operational with its version", async () => {
    fetchMock.mockResolvedValue(
      jsonResponse(200, {
        status: "UP",
        version: "abc1234",
        components: { database: "UP", cache: "UP" },
      }),
    );

    renderPage();

    expect(await screen.findByText("Operational")).toBeInTheDocument();
    expect(screen.getByTestId("api-version")).toHaveTextContent("abc1234");
    expect(screen.getByTestId("web-version")).toHaveTextContent("dev");
    expect(fetchMock).toHaveBeenCalledWith(
      "http://localhost:8080/api/v1/health",
      expect.objectContaining({ credentials: "include" }),
    );
  });

  it("shows the API as unavailable when it reports DOWN", async () => {
    fetchMock.mockResolvedValue(
      jsonResponse(503, {
        status: "DOWN",
        version: "abc1234",
        components: { database: "DOWN", cache: "UP" },
      }),
    );

    renderPage();

    expect(await screen.findByText("Unavailable")).toBeInTheDocument();
    expect(screen.getByText("Retrying automatically…")).toBeInTheDocument();
  });

  it("shows the API as unavailable instead of crashing on a network error", async () => {
    fetchMock.mockRejectedValue(new TypeError("Failed to fetch"));

    renderPage();

    expect(await screen.findByText("Unavailable")).toBeInTheDocument();
    expect(screen.getByTestId("api-version")).toHaveTextContent("—");
  });
});
