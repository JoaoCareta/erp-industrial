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
function serve(units = [plant]) {
  const reads = vi.fn();
  vi.stubGlobal(
    "fetch",
    vi.fn(async (path: string, init?: RequestInit) => {
      if (path === "/api/me/context") return new Response(JSON.stringify({ accountId: "a", units }));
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
  await click("Pessoas do setor");
  expect(screen.getByRole("dialog", { name: "Sair desta tela?" })).toBeTruthy();
  await click("Continuar editando");
  expect(screen.queryByRole("dialog")).toBeNull();
  expect(screen.getByRole("button", { name: "Engenharia" }).getAttribute("aria-current")).toBe("page");
  expect((screen.getByLabelText("Código") as HTMLInputElement).value).toBe("MP-1");
  await click("Pessoas do setor");
  await click("Sair e descartar");
  expect(screen.getByRole("button", { name: "Pessoas do setor" }).getAttribute("aria-current")).toBe("page");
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
  await click("Pessoas do setor");
  expect(screen.getByRole("dialog", { name: "Sair desta tela?" })).toBeTruthy();
  await click("Continuar editando");
  expect((screen.getByLabelText("Código") as HTMLInputElement).value).toBe("MP-1");
  status = 200;
  await send();
  await click("Pessoas do setor");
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

const other = { ...plant, id: "sul", name: "Filial" };

/** A Engenharia aberta na primeira de duas unidades, com o código do cadastro novo digitado. */
async function typeInEngineering(logout = () => {}) {
  sessionStorage.setItem("erp.plant.a", plant.id);
  window.history.replaceState(null, "", "/?page=engineering");
  render(<AppShell token={async () => "jwt"} logout={logout} />);
  await screen.findByRole("button", { name: "Novo produto" });
  await click("Novo produto");
  fireEvent.change(screen.getByLabelText("Código"), { target: { value: "MP-1" } });
}

const typed = () => (screen.getByLabelText("Código") as HTMLInputElement).value;
const picker = () => screen.getByLabelText("Trocar unidade") as HTMLSelectElement;
const pickUnit = (id: string) => act(async () => void fireEvent.change(picker(), { target: { value: id } }));
/** O que o navegador faz ao recarregar ou fechar a aba: com o evento cancelado, ele pergunta antes. */
const closingAsks = () => !window.dispatchEvent(new Event("beforeunload", { cancelable: true }));
const go = (delta: number) =>
  act(async () => {
    const popped = new Promise((resolve) => window.addEventListener("popstate", resolve, { once: true }));
    window.history.go(delta);
    await popped;
  });
const back = () => go(-1);
const shows = (search: string) => waitFor(() => expect(window.location.search).toBe(search));

test("trocar de unidade com algo digitado pergunta antes, e a releitura do contexto não pergunta", async () => {
  const units = [plant, other];
  serve(units);
  await typeInEngineering();
  // A releitura traz algo mudado: a tela aplica sem perguntar e sem descartar.
  units[0] = { ...plant, groupName: "Grupo renomeado", sectors: [{ id: "solda", name: "Solda" }] };
  await act(async () => void fireEvent.focus(window));
  expect(await screen.findByText("Grupo renomeado")).toBeTruthy();
  expect([picker().value, typed()]).toEqual([plant.id, "MP-1"]);
  expect(screen.queryByRole("dialog")).toBeNull();
  await pickUnit(other.id);
  expect(screen.getByRole("dialog", { name: "Sair desta tela?" })).toBeTruthy();
  await click("Continuar editando");
  expect([picker().value, window.location.search, typed()]).toEqual([plant.id, "?page=engineering", "MP-1"]);
  await pickUnit(other.id);
  await click("Sair e descartar");
  expect(picker().value).toBe(other.id);
  expect(screen.queryByLabelText("Código")).toBeNull();
  await pickUnit(plant.id);
  expect(screen.queryByRole("dialog")).toBeNull();
  await settled();
});

test("o Voltar do navegador com algo digitado pergunta antes, e o endereço continua o da tela mostrada", async () => {
  serve([plant, other]);
  await typeInEngineering();
  await click("Pessoas do setor");
  await click("Sair e descartar");
  await click("Engenharia");
  await click("Novo produto");
  fireEvent.change(screen.getByLabelText("Código"), { target: { value: "MP-2" } });
  await back();
  expect(screen.getByRole("dialog", { name: "Sair desta tela?" })).toBeTruthy();
  await click("Continuar editando");
  // A volta ao endereço da tela é um `history.go`, que só termina depois do clique.
  await shows("?page=engineering");
  expect(typed()).toBe("MP-2");
  await back();
  // Descartar antes de a volta terminar repetiria o passo a partir da entrada errada.
  await shows("?page=engineering");
  await click("Sair e descartar");
  await shows("?page=team");
  await waitFor(() => expect(screen.queryByLabelText("Código")).toBeNull());
  await back();
  expect(screen.queryByRole("dialog")).toBeNull();
  await settled();
});

test("Avançar ou Voltar de novo com a pergunta aberta não desalinham o histórico", async () => {
  serve();
  await typeInEngineering();
  await click("Pessoas do setor");
  await click("Sair e descartar");
  await click("Engenharia");
  await click("Pessoas do setor");
  await back();
  await click("Novo produto");
  fireEvent.change(screen.getByLabelText("Código"), { target: { value: "MP-3" } });
  const entries = window.history.length;
  await go(1);
  await click("Continuar editando");
  await shows("?page=engineering");
  expect([window.history.length, typed()]).toEqual([entries, "MP-3"]);
  // A entrada de Avançar continua lá, e perguntar de novo prova que a tela voltou à posição dela.
  await go(1);
  await click("Continuar editando");
  await shows("?page=engineering");
  await back();
  await shows("?page=engineering");
  await back();
  await shows("?page=engineering");
  expect(screen.getByRole("dialog", { name: "Sair desta tela?" })).toBeTruthy();
  await click("Sair e descartar");
  await shows("?page=team");
  await go(1);
  await shows("?page=engineering");
  expect(screen.queryByRole("dialog")).toBeNull();
  await settled();
});

/** O link de âncora da própria tela ("Origem" no razão do estoque): o navegador cria uma entrada sem estado. */
const anchor = (hash: string) =>
  act(async () => {
    const popped = new Promise((resolve) => window.addEventListener("popstate", resolve, { once: true }));
    window.location.hash = hash;
    await popped;
  });
/** O mesmo link outra vez: o navegador troca a entrada por outra sem estado, o que o jsdom não imita. */
const sameAnchor = () =>
  act(async () => {
    window.history.replaceState(null, "");
    window.dispatchEvent(new PopStateEvent("popstate"));
  });

test("a âncora da própria tela não pergunta, e o digitado fica", async () => {
  serve();
  await typeInEngineering();
  // A âncora nasce depois da primeira posição do histórico: na primeira, a entrada sem posição passaria por igual.
  await click("Pessoas do setor");
  await click("Sair e descartar");
  await click("Engenharia");
  await click("Novo produto");
  fireEvent.change(screen.getByLabelText("Código"), { target: { value: "MP-1" } });
  await anchor("movement-1");
  expect(screen.queryByRole("dialog")).toBeNull();
  expect([window.location.search, window.location.hash, typed()]).toEqual(["?page=engineering", "#movement-1", "MP-1"]);
  await settled();
});

test("depois de uma âncora, o Voltar continua alinhado com a tela mostrada", async () => {
  serve();
  await typeInEngineering();
  await click("Pessoas do setor");
  await click("Sair e descartar");
  await click("Engenharia");
  await anchor("movement-1");
  const stamped = window.history.state;
  await sameAnchor();
  expect(window.history.state).toEqual(stamped);
  await click("Novo produto");
  fireEvent.change(screen.getByLabelText("Código"), { target: { value: "MP-4" } });
  // Da âncora para a mesma tela sem ela: nada a perguntar.
  await back();
  expect(screen.queryByRole("dialog")).toBeNull();
  expect([window.location.hash, typed()]).toEqual(["", "MP-4"]);
  await back();
  await click("Continuar editando");
  await shows("?page=engineering");
  expect(typed()).toBe("MP-4");
  await back();
  await shows("?page=engineering");
  await click("Sair e descartar");
  await shows("?page=team");
  await waitFor(() => expect(screen.queryByLabelText("Código")).toBeNull());
  await settled();
});

test("a pergunta aberta é descartada quando a unidade sai da tela", async () => {
  const units = [plant];
  serve(units);
  await typeInEngineering();
  await click("Pessoas do setor");
  const reread = () => act(async () => void fireEvent.focus(window));
  units.pop();
  await reread();
  await screen.findByText("Nenhuma unidade liberada");
  units.push(plant);
  await reread();
  await screen.findByRole("button", { name: "Engenharia" });
  expect(screen.queryByRole("dialog")).toBeNull();
  await settled();
});

test("o aviso do navegador ao fechar a aba só existe enquanto há algo digitado", async () => {
  serve();
  const removed = vi.spyOn(window, "removeEventListener");
  const warned = () => removed.mock.calls.filter(([type]) => type === "beforeunload").length;
  window.history.replaceState(null, "", "/?page=engineering");
  await openEngineering();
  expect(closingAsks()).toBe(false);
  await click("Novo produto");
  const type = () => fireEvent.change(screen.getByLabelText("Código"), { target: { value: "MP-1" } });
  type();
  expect(closingAsks()).toBe(true);
  // O formulário que saiu da tela não conta, e o ouvinte sai com ele.
  const before = warned();
  await click("Cancelar cadastro");
  expect(warned()).toBeGreaterThan(before);
  expect(closingAsks()).toBe(false);
  // Salvo.
  await click("Novo produto");
  type();
  fireEvent.change(screen.getByLabelText("Descrição"), { target: { value: "Vila" } });
  await click("Salvar cadastro");
  expect(closingAsks()).toBe(false);
  await click("Engenharia");
  // Descartado.
  await click("Novo produto");
  type();
  await click("Pessoas do setor");
  await click("Sair e descartar");
  expect(closingAsks()).toBe(false);
  await settled();
});

test("o botão Sair com algo digitado pergunta antes de encerrar a sessão", async () => {
  serve([plant, other]);
  const logout = vi.fn();
  await typeInEngineering(logout);
  await click("Sair");
  expect(screen.getByRole("dialog", { name: "Sair desta tela?" })).toBeTruthy();
  expect(logout).not.toHaveBeenCalled();
  await click("Sair e descartar");
  expect(logout).toHaveBeenCalledTimes(1);
  await settled();
});
