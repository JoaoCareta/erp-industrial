import React from "react";
import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { EngineeringPage } from "../packages/engineering/src";
import type { ApiClient } from "../packages/shared/src/api/http";
import { renderWithPlant } from "./support/renderWithPlant";

afterEach(cleanup);

const png = "data:image/png;base64,aW1hZ2U=";
const product = { id: "kit", value: { code: "KIT", name: "Kit", active: true } };

async function openEditor() {
  const save = vi.fn();
  const api: ApiClient = async <T,>(path: string, method?: string, body?: unknown) => {
    if (method === "PUT" || method === "POST") {
      save(path, body);
      return product as T;
    }
    if (path === "catalog/product/kit/photo") return { dataUrl: png } as T;
    return (path === "catalog/product" ? [product] : []) as T;
  };
  renderWithPlant(<EngineeringPage />, { api, actions: ["engineering.edit"] });
  await waitFor(() => expect(screen.getByRole("button", { name: "Cadastros" }).matches(":disabled")).toBe(false));
  fireEvent.click(screen.getByRole("button", { name: "Cadastros" }));
  fireEvent.change(screen.getByLabelText("Tipo"), { target: { value: "product" } });
  return save;
}

test("mostra a foto, preserva ao salvar dados e remove somente por ação explícita", async () => {
  const save = await openEditor();
  const select = () => fireEvent.click(screen.getByRole("button", { name: "KIT · Kit" }));
  const submit = () =>
    act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Salvar alterações" }));
    });
  select();
  expect((await screen.findByRole<HTMLImageElement>("img", { name: "Foto do item" })).src).toBe(png);
  await submit();
  expect(save.mock.lastCall?.[1]).not.toHaveProperty("photo");
  select();
  await screen.findByRole("img", { name: "Foto do item" });
  const remove = () => fireEvent.click(screen.getByRole("button", { name: "Remover foto" }));
  remove();
  fireEvent.click(screen.getByRole("button", { name: "Manter foto" }));
  expect(screen.getByRole("img", { name: "Foto do item" })).toBeTruthy();
  remove();
  fireEvent.click(within(screen.getByRole("dialog", { name: "Remover foto?" })).getByText("Remover"));
  expect(screen.queryByRole("img", { name: "Foto do item" })).toBeNull();
  await submit();
  expect(save.mock.lastCall?.[1]).toMatchObject({ photo: { dataUrl: null } });
});

test("valida formato e tamanho e envia a nova foto junto com o cadastro", async () => {
  const save = await openEditor();
  fireEvent.change(screen.getByLabelText("Código"), { target: { value: "UF" } });
  fireEvent.change(screen.getByLabelText("Descrição"), { target: { value: "Placa branca" } });
  const upload = (file: File) => fireEvent.change(screen.getByLabelText("Foto do item"), { target: { files: [file] } });
  upload(new File(["x"], "documento.pdf", { type: "application/pdf" }));
  expect(screen.getByRole("alert").textContent).toContain("PNG ou JPEG");
  fireEvent.click(screen.getByRole("button", { name: "Descartar arquivo" }));
  expect(screen.queryByRole("alert")).toBeNull();
  upload(new File([new Uint8Array(524289)], "placa.png", { type: "image/png" }));
  expect(screen.getByRole("alert").textContent).toContain("A foto deve ter até 500 KB.");
  upload(new File(["image"], "placa.png", { type: "image/png" }));
  await screen.findByRole("img", { name: "Foto do item" });
  await act(async () => {
    fireEvent.click(screen.getByRole("button", { name: "Salvar cadastro" }));
  });
  await waitFor(() => expect(save.mock.lastCall).toMatchObject(["catalog/product", { photo: { dataUrl: png } }]));
});

test("descarta a leitura com erro sem reenviar a seleção anterior", async () => {
  const save = await openEditor();
  fireEvent.click(screen.getByRole("button", { name: "KIT · Kit" }));
  await screen.findByRole("img", { name: "Foto do item" });
  const input = screen.getByLabelText<HTMLInputElement>("Foto do item");
  const select = (data: string) =>
    fireEvent.change(input, { target: { files: [new File([data], "foto.png", { type: "image/png" })] } });
  select("outra");
  await waitFor(() => expect(screen.getByRole("img", { name: "Foto do item" }).getAttribute("src")).not.toBe(png));
  vi.spyOn(FileReader.prototype, "readAsDataURL").mockImplementationOnce(function (this: FileReader) {
    this.dispatchEvent(new ProgressEvent("error"));
  });
  select("inválida");
  expect(input.checkValidity()).toBe(false);
  fireEvent.click(screen.getByRole("button", { name: "Descartar arquivo" }));
  expect(input.checkValidity()).toBe(true);
  expect(screen.getByRole("img", { name: "Foto do item" }).getAttribute("src")).toBe(png);
  await act(async () => {
    fireEvent.click(screen.getByRole("button", { name: "Salvar alterações" }));
  });
  expect(save.mock.lastCall?.[1]).not.toHaveProperty("photo");
  vi.restoreAllMocks();
});

test("a foto salva que não carrega oferece Tentar novamente e aparece na nova consulta", async () => {
  let photoReads = 0;
  const api: ApiClient = async <T,>(path: string) => {
    if (path === "catalog/product/kit/photo") {
      photoReads += 1;
      if (photoReads === 1) throw new Error("rede");
      return { dataUrl: png } as T;
    }
    return (path === "catalog/product" ? [product] : []) as T;
  };
  renderWithPlant(<EngineeringPage />, { api, actions: ["engineering.edit"] });
  await waitFor(() => expect(screen.getByRole("button", { name: "Cadastros" }).matches(":disabled")).toBe(false));
  fireEvent.click(screen.getByRole("button", { name: "Cadastros" }));
  fireEvent.change(screen.getByLabelText("Tipo"), { target: { value: "product" } });
  fireEvent.click(screen.getByRole("button", { name: "KIT · Kit" }));
  expect((await screen.findByRole("alert")).textContent).toContain("Não foi possível consultar a foto.");
  expect(screen.queryByRole("img", { name: "Foto do item" })).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Tentar novamente" }));
  expect((await screen.findByRole<HTMLImageElement>("img", { name: "Foto do item" })).src).toBe(png);
  expect(screen.queryByRole("alert")).toBeNull();
  expect(photoReads).toBe(2);
});
