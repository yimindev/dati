import { createPinia, setActivePinia } from "pinia";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { useAuthStore } from "./auth";

const { exchange } = vi.hoisted(() => ({ exchange: vi.fn() }));

vi.mock("~/api/auth", () => ({ exchangeOidcLogin: exchange }));
vi.mock("vue-router", () => ({ useRouter: () => ({}) }));

const storage = { getItem: vi.fn(), setItem: vi.fn() };

beforeEach(() => {
  vi.resetAllMocks();
  vi.stubGlobal("localStorage", storage);
  setActivePinia(createPinia());
});

afterEach(() => {
  vi.unstubAllGlobals();
});

it("establishes the DatI login from the exchange", async () => {
  exchange.mockResolvedValue({ token: "local-jwt" });
  const auth = useAuthStore();

  await auth.completeOidcLogin();

  expect(auth.isLoggedIn).toBe(true);
  expect(auth.loading).toBe(false);
  expect(storage.setItem).toHaveBeenCalledWith("access_token", "local-jwt");
});

it("keeps an existing login when the OIDC exchange fails", async () => {
  storage.getItem.mockReturnValue("existing-jwt");
  exchange.mockRejectedValue(new Error("Exchange expired"));
  const auth = useAuthStore();

  await expect(auth.completeOidcLogin()).rejects.toThrow("Exchange expired");

  expect(auth.token).toBe("existing-jwt");
  expect(auth.loading).toBe(false);
  expect(storage.setItem).not.toHaveBeenCalled();
});
