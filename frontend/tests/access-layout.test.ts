import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { expect, test } from "vitest";

const css = readFileSync(resolve(__dirname, "../packages/access/src/administration.css"), "utf8").replace(/\s+/g, " ");

/** Revalidação RAN03: o nome longo sem espaço de pessoa ou equipe quebra dentro do cartão e do formulário de Permissões. */
test("o nome longo sem espaço quebra dentro do cartão e do formulário, sem esticar a página", () => {
  expect(css).toContain(".ua-card, .ua-form { min-width: 0; overflow-wrap: anywhere;");
});
