import React from "react";
import { act, fireEvent, screen } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { OutsourcingPage } from "../packages/outsourcing/src";
import { ApiError } from "../packages/shared/src/api/http";
import { renderWithPlant } from "./support/renderWithPlant";

const lot = {
  id: "lot",
  number: 2,
  lotNumber: 1,
  piece: "Montagem",
  partner: "Montadora",
  date: "2026-12-02",
  quantity: 3,
  unitPrice: null,
  contractUnit: "kit",
  delivered: 1,
  pending: 2,
  withPartner: 1,
  releaseOnCompletion: false,
  releasedOn: null,
  serviceOnReturned: null,
  deliveries: [{ id: "d", date: "2026-12-03", returned: 1, lost: 1, note: "Quebra" }],
  supplements: [{ id: "s", date: "2026-12-04", quantity: 1, note: "Reposição" }],
};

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
  // Só o motivo: a busca recusada não rodou, então não diz que nenhum lote foi encontrado.
  expect(screen.queryByText("Nenhum lote encontrado.")).toBeNull();
});

test("a remessa recusada depois de uma gravada tira a confirmação anterior: só fica a mensagem da última ação", async () => {
  let sent = 0;
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") {
      sent += 1;
      if (sent > 1) throw new ApiError(409, "Confira a remessa, a data e a quantidade pendente");
      return {};
    }
    if (path === "outsourcing/summary") return [];
    if (path === "outsourcing/orders") return [{ id: "os", number: 10, productName: "Vila", pieces: [] }];
    if (path.startsWith("outsourcing/")) return lot;
    return path.startsWith("outsourcing") ? { items: [], next: null } : [];
  });
  renderWithPlant(<OutsourcingPage />, { api, actions: ["outsourcing.write"] });
  fireEvent.click(await screen.findByText("Nova remessa"));
  const dispatch = () =>
    act(async () => {
      fireEvent.change(screen.getByLabelText("OS e serviço"), { target: { value: "os|kit" } });
      fireEvent.change(screen.getByLabelText("Terceiro"), { target: { value: "Montadora" } });
      fireEvent.change(screen.getByLabelText("Data de envio"), { target: { value: "2026-12-10" } });
      fireEvent.change(screen.getByLabelText("Quantidade enviada"), { target: { value: "1" } });
      fireEvent.change(screen.getByLabelText("Valor unitário do serviço"), { target: { value: "4,50" } });
      fireEvent.click(screen.getByRole("button", { name: "Registrar remessa" }));
    });
  await dispatch();
  expect(await screen.findByText("Remessa registrada.")).toBeTruthy();
  await dispatch();
  expect(await screen.findByText(/Confira a remessa, a data e a quantidade pendente/)).toBeTruthy();
  expect(screen.queryByText("Remessa registrada.")).toBeNull();
});

test("o lote de 1 kit diz cada número no singular", async () => {
  const api = vi.fn(async (path: string) => {
    if (path === "outsourcing/summary")
      return [{ contractUnit: "kit", lots: 1, planned: 3, delivered: 1, pending: 2, lost: 1 }];
    return path === "outsourcing" ? { items: [lot], next: null } : [];
  });
  renderWithPlant(<OutsourcingPage />, { api, actions: ["outsourcing.write"] });
  expect(await screen.findByText("Registrar retorno ou perda · 1 kit com o terceiro")).toBeTruthy();
  const delivered = screen.getAllByText("Entregue").map((dt) => dt.nextElementSibling?.textContent);
  expect(delivered).toEqual(["1 kit", "1 kit"]);
  expect(screen.getByText("1 kit · 1 perda")).toBeTruthy();
  expect(
    screen
      .getByText(/· Reposição$/)
      .closest("li")
      ?.querySelector("strong")?.textContent,
  ).toBe("1 kit");
});
