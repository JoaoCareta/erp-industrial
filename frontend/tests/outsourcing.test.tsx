import React from "react";
import { fireEvent, screen } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { OutsourcingPage } from "../packages/outsourcing/src";
import { ApiError } from "../packages/shared/src/api/http";
import { renderWithPlant } from "./support/renderWithPlant";

test("a busca recusada mostra o motivo do servidor junto do campo, e Terceiros fica de pé", async () => {
  const long = "x".repeat(101);
  const api = vi.fn(async (path: string) => {
    if (path === "outsourcing/summary") return [];
    if (path.startsWith("outsourcing?q=")) throw new ApiError(400, "Busque com até 100 caracteres");
    return path === "outsourcing" ? { items: [], next: null } : [];
  });
  renderWithPlant(<OutsourcingPage />, { api, actions: ["outsourcing.write"] });
  fireEvent.change(await screen.findByLabelText("Pesquisar OS, peça ou terceiro"), { target: { value: long } });
  expect((await screen.findByRole("alert")).textContent).toBe("Busque com até 100 caracteres");
  expect(screen.getByLabelText<HTMLInputElement>("Pesquisar OS, peça ou terceiro").value).toBe(long);
  expect(screen.getByRole("heading", { name: "Serviços de terceiros" })).toBeTruthy();
  expect(screen.getByText("Nova remessa")).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Tentar novamente" })).toBeNull();
});
