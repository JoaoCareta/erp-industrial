import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { expect, test } from "vitest";

const css = readFileSync(resolve(__dirname, "../packages/access/src/administration.css"), "utf8").replace(/\s+/g, " ");

/** Revalidação RAN03: o nome longo sem espaço de pessoa ou equipe quebra dentro do cartão e do formulário de Permissões. */
test("o nome longo sem espaço quebra dentro do cartão e do formulário, sem esticar a página", () => {
  expect(css).toContain(".ua-card, .ua-form { min-width: 0; overflow-wrap: anywhere;");
});

/** Revalidação RAN04: palavra curta nunca parte; o Histórico rola dentro da caixa e a lista Pessoas tem coluna larga. */
test("o Histórico e a lista Pessoas não partem palavra curta", () => {
  expect(css).toContain(".ua-history th, .ua-history td { overflow-wrap: normal;");
  expect(css).toContain(".ua-person-list { grid-template-columns: repeat(auto-fit, minmax(min(100%, 14rem), 1fr)); }");
});
