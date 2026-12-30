import { ESLint, type Linter } from "eslint";
import { resolve } from "node:path";
import { beforeAll, describe, expect, it } from "vitest";

/**
 * O caso errado de cada regra do lint do front (padrão 10/10, item 8): número solto, dinheiro formatado ou calculado
 * fora de `@erp/shared`, e um `eslint-disable` que não cala mais nada. O texto é lido como se fosse de um pacote; sem os
 * tipos do projeto, que um arquivo de mentira não tem, as regras tipadas da configuração ficam de fora, e a do contrato
 * tem o caso dela à parte, no lugar de um arquivo que existe.
 */
const untyped: Linter.Config = {
  files: ["**/*.{ts,tsx}"],
  languageOptions: { parserOptions: { projectService: false } },
  rules: { "@typescript-eslint/prefer-optional-chain": "off", "contract/types": "off" },
};
const eslint = new ESLint({ cwd: resolve(import.meta.dirname, ".."), overrideConfig: untyped });
// A primeira análise carrega a configuração e os plugins: sob carga passa dos 5 s de um caso, então acontece antes deles.
const LOAD_MILLIS = 180_000;

async function rules(text: string, path = "packages/sales/src/fixture.ts"): Promise<string[]> {
  const [result] = await eslint.lintText(text, { filePath: path });
  return result.messages.map((message) => message.ruleId ?? message.message);
}

describe("lint do front", () => {
  beforeAll(() => eslint.lintText("", { filePath: "packages/sales/src/fixture.ts" }), LOAD_MILLIS);

  it("reprova número solto e aceita 0, 1, -1 e 100", async () => {
    expect(await rules("export const late = (days: number) => days > 7;\n")).toContain(
      "@typescript-eslint/no-magic-numbers",
    );
    expect(await rules("export const share = (part: number) => (part * 100) / 1 - 0;\n")).toEqual([]);
  });

  it("reprova moeda e porcentagem formatadas fora de @erp/shared", async () => {
    const text = 'export const brl = new Intl.NumberFormat("pt-BR", { style: "currency", currency: "BRL" });\n';
    expect(await rules(text)).toContain("no-restricted-syntax");
    expect(await rules(text, "packages/shared/src/fixture.ts")).toEqual([]);
  });

  it("reprova conta de dinheiro fora de @erp/shared", async () => {
    expect(await rules("export const cents = (item: { priceCents: string }) => BigInt(item.priceCents);\n")).toContain(
      "no-restricted-syntax",
    );
    expect(await rules("export const whole = (value: number) => Math.round(value);\n")).toContain(
      "no-restricted-syntax",
    );
    expect(await rules("export const id = (key: string) => BigInt(key);\n")).toEqual([]);
  });

  it("reprova soma, desconto e texto de dinheiro montados fora de @erp/shared", async () => {
    const units = 'import { minorUnits } from "@erp/shared/format/money";\n';
    const wrong = [
      units + "export const total = (values: string[]) => values.reduce((sum, v) => sum + minorUnits(v), 0n);\n",
      "export const discount = (ref: number, price: number) => ref - price;\n",
      "export const fees = (commission: number, payment: number) => commission + payment;\n",
      "export const net = (margin: number, tax: number) => margin - tax;\n",
      'import { WHOLE_BPS } from "@erp/shared/format/money";\nexport const rest = (bps: number) => WHOLE_BPS - bps;\n',
      "export const text = (value: number) => value.toFixed(1);\n",
      'export const brl = (text: string) => "Total · R$ " + text;\n',
      "export const brl = (text: string) => `R$ ${text}`;\n",
      'export const share = (part: number, whole: number) => ((100 * part) / whole).toLocaleString("pt-BR");\n',
    ];
    for (const text of wrong) expect(await rules(text), text).toContain("no-restricted-syntax");
    const right = [
      units + 'export const query = (direct: string) => "&direct=" + minorUnits(direct);\n',
      units + "export const above = (cost: string, price: string) => minorUnits(cost) > minorUnits(price);\n",
      'import { bpsDecimal } from "@erp/shared/format/money";\n' +
        "export const fees = (commission: number, payment: number) => bpsDecimal(commission, payment);\n",
      'export const label = "Compras líquidas (R$)";\n',
      'export const amount = (value: string) => Number(value).toLocaleString("pt-BR", { maximumFractionDigits: 1 });\n',
    ];
    for (const text of right) expect(await rules(text), text).toEqual([]);
  });

  it("reprova a falha de leitura trocada por lista vazia fora de @erp/shared", async () => {
    const head = 'type Read = { value: string[] | "error" | null };\n';
    const wrong = [
      "export const rows = (read: Read) => (Array.isArray(read.value) ? read.value : []);\n",
      "export const rows = (read: Read) => (read.value && Array.isArray(read.value) ? read.value : []);\n",
      'export const rows = (read: Read) => (read.value === "error" ? [] : read.value);\n',
      'export const rows = (read: Read) => (read.value !== "error" ? read.value : []);\n',
      'export const rows = (read: Read) => (read.value !== "error" && read.value) || [];\n',
      'export const rows = (read: Read) => (read.value === null || read.value === "error" ? [] : read.value);\n',
      'export const rows = (read: Read) => (read.value && read.value !== "error" ? read.value : []);\n',
      'const NONE: string[] = [];\nexport const rows = (read: Read) => (read.value === "error" ? NONE : read.value);\n',
      'export const count = (read: Read) => (read.value === "error" ? 0 : read.value?.length);\n',
    ];
    for (const text of wrong) expect(await rules(head + text), text).toContain("no-restricted-syntax");
    expect(await rules(head + wrong[0], "packages/shared/src/fixture.ts")).toEqual([]);
    const right = [
      "export const found = (read: Read) => (Array.isArray(read.value) ? read.value[0] : undefined);\n",
      'export const read = (read: Read) => (read.value === "error" ? null : read.value);\n',
    ];
    for (const text of right) expect(await rules(head + text), text).toEqual([]);
  });

  it("reprova limite de texto ou de número escrito na tela e aceita o de textLimits e numberLimits", async () => {
    const head = 'import { textLimits } from "@erp/shared/domain/textLimits";\n';
    const path = "packages/sales/src/fixture.tsx";
    const wrong = [
      'export const field = { name: "reason", maxLength: 500 };\n',
      "const LIMIT = 500;\nexport const field = { maxLength: LIMIT };\n",
      "export const Name = () => <input maxLength={160} />;\n",
      'export const Name = () => <input maxLength="160" />;\n',
      'import { TextInput } from "./TextInput";\nexport const Name = () => <TextInput label="Nome" max={160} />;\n',
      "const NAME_MAX = 160;\nexport const long = (name: string) => name.length > NAME_MAX;\n",
      'import { isText } from "@erp/shared/commands/intent";\n' +
        "const LIMIT = 500;\nexport const reason = (raw: unknown) => isText(raw, LIMIT);\n",
      "const LIMIT = 500;\nexport const long = (name: string) => name.trim().length > LIMIT;\n",
      "const LIMIT = 500;\nexport const Name = () => <input pattern={`.{1,${LIMIT}}`} />;\n",
      "export const PIECES_PER_UNIT_MAX = 100_000;\n",
      'const LIMIT = 999;\nexport const Kits = () => <input type="number" max={LIMIT} />;\n',
      'import { KITS_MAX } from "@erp/shared/format/quantity";\nimport { TextInput } from "./TextInput";\n' +
        'export const Name = () => <TextInput label="Nome" max={KITS_MAX} />;\n',
      'import { INT_MAX } from "@erp/shared/commands/intent";\nimport { TextInput } from "./TextInput";\n' +
        'export const Name = () => <TextInput label="Nome" max={INT_MAX} />;\n',
    ];
    for (const text of wrong) expect(await rules(text, path), text).toEqual(["no-restricted-syntax"]);
    const right = [
      head + 'export const field = { name: "reason", maxLength: textLimits.note };\n',
      head + "export const Name = () => <input maxLength={textLimits.name} />;\n",
      head + "export const long = (name: string) => name.length > textLimits.name;\n",
      "export const Name = ({ maxLength }: { maxLength: number }) => <input maxLength={maxLength} />;\n",
      "export const Name = (field: { maxLength?: number }) => <input maxLength={field.maxLength} />;\n",
      "export const kept = ({ maxLength, ...rest }: { maxLength: number }) => ({ ...rest, maxLength });\n",
      "const ROWS = 20;\nexport const full = (rows: string[]) => rows.length >= ROWS;\n",
      'import { KITS_MAX } from "@erp/shared/format/quantity";\n' +
        'export const Kits = () => <input type="number" max={KITS_MAX} />;\n',
      'import { numberLimits } from "@erp/shared/domain/numberLimits";\n' +
        'export const Posts = () => <input type="number" max={numberLimits.stations} />;\n',
    ];
    for (const text of right) expect(await rules(text, path), text).toEqual([]);
  });

  it("reprova o ! de não nulo também em testes, e2e e operações", async () => {
    const wrong = "export const last = (lines: string[]) => lines.at(-1)!;\n";
    const right =
      'import { checkNotNull } from "../tests/support/checkNotNull";\n' +
      'export const last = (lines: string[]) => checkNotNull(lines.at(-1), "última linha");\n';
    for (const path of [
      "tests/fixture.test.ts",
      "e2e/fixture.spec.ts",
      "operations/fixture.spec.ts",
      "staging/fixture.spec.ts",
    ]) {
      expect(await rules(wrong, path), path).toContain("@typescript-eslint/no-non-null-assertion");
      expect(await rules(right, path), path).toEqual([]);
    }
  });

  /** Falta em parte dos navegadores que o build aceita (Safari antes do 17.4): a tela ficaria em "Carregando…". */
  it("reprova o AbortSignal.any e aceita o AbortSignal.timeout", async () => {
    expect(
      await rules("export const either = (a: AbortSignal, b: AbortSignal) => AbortSignal.any([a, b]);\n"),
    ).toContain("no-restricted-properties");
    expect(await rules("export const soon = () => AbortSignal.timeout(100);\n")).toEqual([]);
  });

  it("não deixa comentário calar uma regra", async () => {
    const text =
      "// eslint-disable-next-line @typescript-eslint/no-magic-numbers\nexport const late = (days: number) => days > 7;\n";
    expect(await rules(text)).toContain("@typescript-eslint/no-magic-numbers");
  });
});

/** O tipo da resposta da API vem do contrato: o campo que muda no `docs/openapi.json` quebra a compilação da tela. */
describe("tipo da resposta da API", () => {
  const typed = new ESLint({ cwd: resolve(import.meta.dirname, "..") });
  const head =
    'import type { ApiClient } from "@erp/shared/api/http";\n' +
    'import type { components } from "@erp/shared/api/schema";\n' +
    'import { useRead } from "@erp/shared/reads/useRead";\n' +
    'type Sale = components["schemas"]["Sale"];\n';
  const handmade = async (text: string) => {
    const [result] = await typed.lintText(head + text, { filePath: "packages/sales/src/api.ts" });
    expect(result.messages.filter((message) => message.fatal)).toEqual([]);
    return result.messages.filter((message) => message.ruleId === "contract/types").map((message) => message.message);
  };

  it(
    "reprova o escrito à mão e aceita o que deriva do contrato",
    async () => {
      const wrong = {
        id: 'export const useSales = (api: ApiClient) => useRead<{ id: string }[]>(api, "sales");\n',
        revision: 'export const changes = (api: ApiClient) => api<{ revision: string }>("changes");\n',
        mine: 'export const sale = (api: ApiClient) => api<Sale & { mine: string }>("sales/1");\n',
        T: 'export const load = <T,>(api: ApiClient) => api<T>("sales");\n',
      };
      for (const [name, text] of Object.entries(wrong))
        expect(await handmade(text), text).toEqual([
          `Tipo de resposta escrito à mão (${name}): use components["schemas"], do contrato.`,
        ]);
      const hidden = {
        'export const useSales = (api: ApiClient) => useRead(api, "sales");\n':
          "useRead sem o tipo da resposta: escreva-o entre <>, do contrato.",
        'export const sale = async (api: ApiClient) => (await api<unknown>("sales/1")) as { mine: string };\n':
          "Conversão da resposta da API: dê à chamada o tipo do contrato, entre <>.",
      };
      for (const [text, message] of Object.entries(hidden)) expect(await handmade(text), text).toEqual([message]);
      const right = [
        'export const useSales = (api: ApiClient) => useRead<Sale[]>(api, "sales");\n',
        'export const sold = (api: ApiClient) => api<Pick<Sale, "id" | "status"> & { status: "confirmed" }>("sales/1");\n',
        'export const count = (api: ApiClient) => api<number>("sales");\n',
        'export const inside = (api: ApiClient): ApiClient => (path, method) => api("units/" + path, method);\n',
      ];
      for (const text of right) expect(await handmade(text), text).toEqual([]);
    },
    LOAD_MILLIS,
  );
});
