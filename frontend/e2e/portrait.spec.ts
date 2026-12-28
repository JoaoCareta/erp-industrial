import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { isDeepStrictEqual } from "node:util";
import { test, expect, type Page } from "@playwright/test";
import { menu } from "../packages/app/src/menu";
import { checkNotNull } from "../tests/support/checkNotNull";

type Screen = { headings: string[]; buttons: string[]; columns: string[]; fields: string[] };
type Portrait = Record<string, { menu: string[]; pages: Record<string, Screen> }>;

const PROFILES = ["admin", "operador", "lider", "regional", "gerente-birigui"];
const FILE = resolve("e2e/portrait/ui-portrait.json");

/**
 * Onde só há dados: linhas de tabela, itens de lista, opções, datas, mensagens de estado e as raias do Kanban
 * (uma por setor cadastrado), a lista de pessoas e o nome da pessoa aberta. Nada dentro deles entra no retrato.
 */
const DATA_AREAS =
  "tbody, li, option, time, output, [role=status], [aria-live], .kanban-lane, .ua-person-list button, .ua-detail .ua-heading h3";
/** Números, quantidades, datas, horários e contadores ("3 cartões", "Últimas 168 horas") ficam fora. */
const HAS_NUMBER = /\d/;
/** Textos com o nome de um registro no fim: fica só a parte fixa. */
const RECORD_NAME_SUFFIX =
  /^(Equipe de|Visão de|Kanban de|Ver Kanban como|Excluir setor|Configurar taxas de|Taxas de|Roteiro de) .+$/;

/** Prazo de cada tela: o servidor acabou de subir e pode dividir a máquina com outra verificação. */
const SCREEN_MS = 20_000;

async function login(page: Page, user: string) {
  await page.goto("/");
  const title = page.getByRole("heading", { name: "Acessar estação", exact: true });
  await expect(title).toBeVisible({ timeout: SCREEN_MS });
  await page.locator("#username").fill(user);
  await page.locator("#password").fill("demo-industrial");
  await page.locator("#kc-login").click();
}

function structure(texts: string[]): string[] {
  const kept = texts
    .map((text) => text.replace(/\s+/g, " ").trim())
    .filter((text) => text && !HAS_NUMBER.test(text))
    .map((text) => text.replace(RECORD_NAME_SUFFIX, "$1 …"));
  return [...new Set(kept)].sort((a, b) => a.localeCompare(b, "pt-BR"));
}

/** Lê a tela uma vez: textos da estrutura fora das áreas de dados, só do que está visível. */
async function readScreen(page: Page): Promise<Screen & { loading: boolean }> {
  const root = (await page.locator("main").count()) ? page.locator("main") : page.locator("body");
  const raw = await root.evaluate((scope, dataAreas) => {
    const shown = (el: Element) => el.checkVisibility() && !el.closest(dataAreas);
    const text = (el: Element) => {
      const copy = el.cloneNode(true) as Element;
      copy.querySelectorAll("input, select, textarea, time, output").forEach((child) => child.remove());
      return copy.textContent ?? "";
    };
    const name = (el: Element) => {
      const aria = el.getAttribute("aria-label");
      if (aria) return aria;
      const labels = (el as HTMLInputElement).labels;
      if (labels?.length) return text(labels[0]);
      return el instanceof HTMLButtonElement || el.getAttribute("role") === "button" ? text(el) : "";
    };
    const all = (selector: string, read: (el: Element) => string) =>
      Array.from(scope.querySelectorAll(selector)).filter(shown).map(read);
    return {
      headings: all("h1, h2, h3, h4, h5, h6, [role=heading]", text),
      buttons: all("button, [role=button]", name),
      columns: all("thead th, [role=columnheader]", text),
      fields: all("input:not([type=hidden]), select, textarea", name),
      // Só o que está à vista: um bloco fechado (como o histórico do Kanban) não consulta até ser aberto.
      loading: /Consultando|Carregando|Abrindo a tela/.test((scope as HTMLElement).innerText),
    };
  }, DATA_AREAS);
  return {
    headings: structure(raw.headings),
    buttons: structure(raw.buttons),
    columns: structure(raw.columns),
    fields: structure(raw.fields),
    loading: raw.loading,
  };
}

/** Tempo consultando ou abrindo a tela depois do qual a tela é aberta de novo pelo menu. */
const STUCK_MS = 8_000;

/**
 * Espera a tela terminar de consultar e ficar igual em duas leituras seguidas, com 400 ms entre elas. Presa em
 * "Consultando" por [STUCK_MS] (uma resposta retida no Docker do Windows), a tela é aberta de novo ([reopen]), que repete as
 * leituras, dentro do mesmo prazo.
 */
async function stableScreen(page: Page, reopen?: () => Promise<void>): Promise<Screen> {
  let previous: Screen | undefined;
  let screen: Screen | undefined;
  let since = Date.now();
  await expect(async () => {
    const { loading, ...current } = await readScreen(page);
    if (!loading) since = Date.now();
    else if (reopen && Date.now() - since >= STUCK_MS) {
      since = Date.now();
      await reopen();
    }
    const before = previous;
    previous = loading ? undefined : current;
    expect(loading).toBe(false);
    expect(current).toEqual(before);
    screen = current;
  }).toPass({ intervals: [400], timeout: SCREEN_MS });
  return checkNotNull(screen, "leitura da tela");
}

test("retrato das telas por perfil", { tag: "@sozinho" }, async ({ browser }) => {
  test.setTimeout(600_000);
  const portrait: Portrait = {};
  for (const profile of PROFILES) {
    const context = await browser.newContext({ baseURL: test.info().project.use.baseURL });
    const page = await context.newPage();
    await login(page, profile);
    const nav = page.getByRole("navigation", { name: "Menu principal" });
    await expect(page.getByRole("main")).toBeVisible();
    await expect(page.getByRole("heading", { name: "Carregando…" })).toHaveCount(0);
    const pages: Record<string, Screen> = {};
    const labels = (await nav.count()) ? await nav.getByRole("button").allInnerTexts() : [];
    if (labels.length === 0) {
      // Com uma tela só o menu some: a tela aberta é a do título, ou a tela inicial quando não há módulo.
      const title = await page.locator("main h1").first().innerText();
      const entry = menu.find((item) => item.label === title.trim());
      if (entry) labels.push(entry.label);
      pages[entry?.page ?? "inicial"] = await stableScreen(page);
    } else {
      for (const label of labels) {
        const entry = checkNotNull(
          menu.find((item) => item.label === label.trim()),
          "item do menu",
        );
        const item = nav.getByRole("button", { name: entry.label, exact: true });
        await item.click();
        await expect(item).toHaveAttribute("aria-current", "page");
        // Clicar de novo no item aberto recarrega a tela e repete as consultas.
        pages[entry.page] = await stableScreen(page, () => item.click());
        // As abas do Estoque trocam a tela: a de Peças também entra no retrato.
        const parts = page.getByRole("tab", { name: "Peças", exact: true });
        if (entry.page === "stock" && (await parts.count())) {
          await parts.click();
          pages["stock/parts"] = await stableScreen(page);
        }
      }
    }
    portrait[profile] = { menu: structure(labels), pages };
    await context.close();
  }

  const recorded: unknown = existsSync(FILE) ? JSON.parse(readFileSync(FILE, "utf8")) : undefined;
  // O verify.ps1 -Stage Portraits -Update pede o retrato atual por cima do comitado; a revisão fica com a diferença no git.
  if (
    recorded === undefined ||
    (process.env.ERP_PORTRAIT_UPDATE === "true" && !isDeepStrictEqual(recorded, portrait))
  ) {
    mkdirSync(dirname(FILE), { recursive: true });
    writeFileSync(FILE, JSON.stringify(portrait, null, 2) + "\n");
    if (recorded !== undefined) return;
    throw new Error("Retrato gravado em " + FILE + ". Revise o arquivo (só estrutura, nenhum dado) e rode de novo.");
  }
  expect(portrait).toEqual(recorded);
});
