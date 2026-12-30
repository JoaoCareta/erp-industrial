import React from "react";
import { act, fireEvent, render, screen, within } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { AppShell } from "../packages/app/src/AppShell";
import { settled } from "./support/settled";

const FINANCE = "https://financeiro.example";
const LINK = { name: "Financeiro (abre em nova aba)" };

/** Abre a estação de uma pessoa com as ações dadas e, se houver, o endereço que o servidor mandou. */
async function openStation(actions: string[], financeUrl?: string | null) {
  const plant = { id: "eduk", name: "Fábrica", groupName: "Mundo Eduk", actions, sectors: [], financeUrl };
  window.history.replaceState(null, "", "/");
  vi.stubGlobal(
    "fetch",
    vi.fn(async (path: string) =>
      path === "/api/me/context"
        ? new Response(JSON.stringify({ accountId: "a", units: [plant] }))
        : new Response("[]"),
    ),
  );
  render(<AppShell token={async () => "jwt"} logout={() => {}} />);
  await screen.findByRole("link", { name: "Pular para o conteúdo" });
  await settled();
}

test("com o endereço, o Financeiro fecha o grupo Comercial e abre em outra aba", async () => {
  await openStation(["engineering.read", "purchases.read"], FINANCE);
  const group = screen.getByRole("group", { name: "Comercial" });
  const link = within(group).getByRole("link", LINK);
  expect(group.lastElementChild).toBe(link);
  expect(link.getAttribute("href")).toBe(FINANCE);
  expect(link.getAttribute("target")).toBe("_blank");
  expect(link.getAttribute("rel")).toBe("noopener");
  link.focus();
  expect(document.activeElement).toBe(link);
});

test("sem o endereço, o menu não tem o Financeiro", async () => {
  await openStation(["engineering.read", "purchases.read"], null);
  expect(screen.getByRole("navigation", { name: "Menu principal" })).toBeTruthy();
  expect(screen.queryByRole("link", LINK)).toBeNull();
});

test("quem só abre uma tela também vê o menu, com o Financeiro no grupo dele", async () => {
  await openStation(["engineering.read"], FINANCE);
  const menu = within(screen.getByRole("navigation", { name: "Menu principal" }));
  const groups = menu.getAllByRole("group").map((group) => group.getAttribute("aria-label"));
  expect(groups).toEqual(["Comercial", "Cadastro e gestão"]);
  expect(menu.getByRole("link", LINK)).toBeTruthy();
  expect(menu.getByRole("button", { name: "Engenharia", current: "page" })).toBeTruthy();
});

test("quem só tem o Financeiro vê o menu com ele", async () => {
  await openStation([], FINANCE);
  expect(screen.getByRole("heading", { name: "Nenhum módulo liberado", level: 1 })).toBeTruthy();
  const menu = within(screen.getByRole("navigation", { name: "Menu principal" }));
  expect(menu.getByRole("group", { name: "Comercial" })).toBeTruthy();
  expect(menu.getByRole("link", LINK)).toBeTruthy();
  expect(menu.queryAllByRole("button")).toHaveLength(0);
});

test("abrir o Financeiro não pergunta pelo que não foi salvo nem mexe na tela aberta", async () => {
  await openStation(["engineering.read", "engineering.edit"], FINANCE);
  await act(async () => {
    fireEvent.click(await screen.findByRole("button", { name: "Novo produto" }));
  });
  fireEvent.change(screen.getByLabelText("Código"), { target: { value: "MP-1" } });
  await act(async () => {
    fireEvent.click(screen.getByRole("link", LINK));
  });
  expect(screen.queryByRole("dialog")).toBeNull();
  expect((screen.getByLabelText("Código") as HTMLInputElement).value).toBe("MP-1");
  await settled();
});
