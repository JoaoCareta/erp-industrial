import React, { StrictMode } from "react";
import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { AppShell } from "../packages/app/src/AppShell";
import { checkNotNull } from "./support/checkNotNull";
import { useUnsavedEdits } from "../packages/app/src/ReloadGuard";
import { ConfirmDialog } from "../packages/shared/src/ui/ConfirmDialog";
import { settled } from "./support/settled";

const plant = {
  id: "eduk",
  name: "Fábrica",
  groupName: "Mundo Eduk",
  actions: ["engineering.edit", "engineering.read", "team.read"],
  sectors: [{ id: "corte", name: "Corte" }],
};

/** Conta as leituras do catálogo: cada recarga da Engenharia relê as listas. */
function serve() {
  const reads = vi.fn();
  vi.stubGlobal(
    "fetch",
    vi.fn(async (path: string, init?: RequestInit) => {
      if (path === "/api/me/context") return new Response(JSON.stringify({ accountId: "a", units: [plant] }));
      if (path.endsWith("/catalog/category")) reads();
      if (init?.method === "POST")
        return new Response(JSON.stringify({ id: "novo", value: JSON.parse(String(init.body)) }));
      return new Response("[]");
    }),
  );
  return reads;
}

const click = async (name: string) => {
  await act(async () => {
    fireEvent.click(screen.getByRole("button", { name }));
  });
};

async function openEngineering() {
  render(<AppShell token={async () => "jwt"} logout={() => {}} />);
  await screen.findByRole("button", { name: "Novo produto" });
}

test("clicar de novo na aba aberta recarrega a tela sem perguntar quando nada foi alterado", async () => {
  const reads = serve();
  await openEngineering();
  await waitFor(() => expect(reads).toHaveBeenCalledTimes(1));
  await click("Novo produto");
  expect(screen.getByRole("heading", { name: "Cadastros" })).toBeTruthy();
  await click("Engenharia");
  expect(screen.queryByRole("dialog")).toBeNull();
  await waitFor(() => expect(reads).toHaveBeenCalledTimes(2));
  expect(screen.queryByRole("heading", { name: "Cadastros" })).toBeNull();
  await settled();
});

test("com um cadastro alterado e não salvo, pergunta antes de recarregar e descarta só na confirmação", async () => {
  const reads = serve();
  await openEngineering();
  await click("Novo produto");
  fireEvent.change(screen.getByLabelText("Código"), { target: { value: "MP-1" } });
  await click("Engenharia");
  expect(screen.getByRole("dialog", { name: "Recarregar a tela?" })).toBeTruthy();
  await click("Continuar editando");
  expect(screen.queryByRole("dialog")).toBeNull();
  expect((screen.getByLabelText("Código") as HTMLInputElement).value).toBe("MP-1");
  await click("Engenharia");
  await click("Recarregar e descartar");
  await waitFor(() => expect(reads).toHaveBeenCalledTimes(2));
  expect(screen.queryByLabelText("Código")).toBeNull();
  await settled();
});

test("com um cadastro alterado e não salvo, pergunta antes de trocar de aba e só sai na confirmação", async () => {
  serve();
  await openEngineering();
  await click("Novo produto");
  fireEvent.change(screen.getByLabelText("Código"), { target: { value: "MP-1" } });
  await click("Equipe");
  expect(screen.getByRole("dialog", { name: "Sair desta tela?" })).toBeTruthy();
  await click("Continuar editando");
  expect(screen.queryByRole("dialog")).toBeNull();
  expect(screen.getByRole("button", { name: "Engenharia" }).getAttribute("aria-current")).toBe("page");
  expect((screen.getByLabelText("Código") as HTMLInputElement).value).toBe("MP-1");
  await click("Equipe");
  await click("Sair e descartar");
  expect(screen.getByRole("button", { name: "Equipe" }).getAttribute("aria-current")).toBe("page");
  expect(screen.queryByLabelText("Código")).toBeNull();
  await click("Engenharia");
  expect(screen.queryByRole("dialog")).toBeNull();
  await settled();
});

test("formulário enviado ou fechado não conta como alteração pendente", async () => {
  serve();
  await openEngineering();
  await click("Novo produto");
  fireEvent.change(screen.getByLabelText("Código"), { target: { value: "MP-1" } });
  await click("Cancelar cadastro");
  await click("Engenharia");
  expect(screen.queryByRole("dialog")).toBeNull();
  await click("Novo produto");
  fireEvent.change(screen.getByLabelText("Código"), { target: { value: "MP-2" } });
  fireEvent.change(screen.getByLabelText("Descrição"), { target: { value: "Vila" } });
  await act(async () => {
    fireEvent.click(screen.getByRole("button", { name: "Salvar cadastro" }));
  });
  await click("Engenharia");
  expect(screen.queryByRole("dialog")).toBeNull();
  await settled();
});

/** Achado 2 do manual: a recusa do servidor não grava nada, então o digitado continua por salvar. */
test("o cadastro recusado pelo servidor volta a contar como alteração pendente, e o aceito depois dele não", async () => {
  serve();
  let status = 409;
  const answer = checkNotNull(vi.mocked(fetch).getMockImplementation(), "fetch simulado");
  vi.mocked(fetch).mockImplementation(async (path, init) => {
    if (init?.method === "POST" && status !== 200)
      return new Response(JSON.stringify({ error: "Código já cadastrado" }), { status });
    return answer(path, init);
  });
  await openEngineering();
  await click("Novo produto");
  fireEvent.change(screen.getByLabelText("Código"), { target: { value: "MP-1" } });
  fireEvent.change(screen.getByLabelText("Descrição"), { target: { value: "Vila" } });
  const send = () =>
    act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Salvar cadastro" }));
    });
  await send();
  expect(screen.getByRole("alert").textContent).toContain("Código já cadastrado");
  await click("Equipe");
  expect(screen.getByRole("dialog", { name: "Sair desta tela?" })).toBeTruthy();
  await click("Continuar editando");
  expect((screen.getByLabelText("Código") as HTMLInputElement).value).toBe("MP-1");
  status = 200;
  await send();
  await click("Equipe");
  expect(screen.queryByRole("dialog")).toBeNull();
  await settled();
});

test("no modo estrito a janela de confirmação abre uma vez só", () => {
  const showModal = vi.spyOn(HTMLDialogElement.prototype, "showModal");
  render(
    <StrictMode>
      <ConfirmDialog title="Excluir?" confirm="Excluir" cancel="Manter" onConfirm={vi.fn()} close={vi.fn()}>
        Texto
      </ConfirmDialog>
    </StrictMode>,
  );
  expect(showModal).toHaveBeenCalledTimes(1);
});

/** Permissões grava dentro do próprio envio, sem espera antes; a recusa da tela, que nem chama o servidor, também não grava. */
test("o formulário que grava dentro do envio e o que a tela recusa continuam por salvar", async () => {
  const saved = vi.fn(async () => Promise.reject(new Error("Login já cadastrado")));
  let pending = () => false;
  function Page() {
    const edits = useUnsavedEdits();
    pending = edits.pending;
    const api = edits.guarded(saved as never);
    const save = (event: React.SubmitEvent<HTMLFormElement>) => {
      event.preventDefault();
      if (new FormData(event.currentTarget).get("login") !== "0") api("people/ana", "PUT", {}).catch(() => {});
    };
    return (
      <main {...edits.watch}>
        <form noValidate onSubmit={save}>
          <input aria-label="Login" name="login" />
        </form>
      </main>
    );
  }
  render(<Page />);
  const login = screen.getByLabelText("Login");
  const send = () => act(async () => void fireEvent.submit(login.closest("form") as HTMLFormElement));
  fireEvent.change(login, { target: { value: "bia" } });
  await send();
  expect([saved.mock.calls.length, pending()]).toEqual([1, true]);
  // O navegador aceita o valor, e quem recusa é a tela, sem gravar: como a quantidade 0 em Compras.
  fireEvent.change(login, { target: { value: "0" } });
  await send();
  expect([saved.mock.calls.length, pending()]).toEqual([1, true]);
  saved.mockImplementation(async () => ({}) as never);
  fireEvent.change(login, { target: { value: "caio" } });
  await send();
  expect([saved.mock.calls.length, pending()]).toEqual([2, false]);
});

/** A conta de custo, a da separação e a da reposição não gravam nada: o que se digitou nelas não prende a tela. */
test("o formulário que só calcula não conta como alteração pendente", () => {
  let pending = () => false;
  function Page() {
    const edits = useUnsavedEdits();
    pending = edits.pending;
    return (
      <main {...edits.watch}>
        <form data-calculates>
          <input aria-label="Unidades para simular" />
        </form>
      </main>
    );
  }
  render(<Page />);
  fireEvent.change(screen.getByLabelText("Unidades para simular"), { target: { value: "2" } });
  expect(pending()).toBe(false);
});
