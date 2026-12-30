import { existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, relative, resolve } from "node:path";
import { afterEach, describe, expect, it } from "vitest";

/**
 * As regras D1 a D5 do plano de modularização no front, e a D6 do `shared`: a resolução de módulos guarda as
 * fronteiras (cada contexto exporta só o `index.ts`), e este teste guarda o que ela não vê — o caminho relativo que
 * sai do pacote e a dependência declarada que difere da importada (o npm põe todos os pacotes em node_modules,
 * declarados ou não).
 */
const SCOPE = "@erp/";
const SHARED = "@erp/shared";
const APP = "@erp/app";
const SPECIFIER = /\b(?:from|import)\s*\(?\s*["']([^"']+)["']/g;

type Manifest = { name: string; dependencies?: Record<string, string>; exports?: unknown };

function sources(folder: string): string[] {
  return readdirSync(folder, { withFileTypes: true }).flatMap((entry) => {
    const path = join(folder, entry.name);
    if (entry.isDirectory()) return sources(path);
    return /\.tsx?$/.test(entry.name) ? [path] : [];
  });
}

function json<T>(path: string): T {
  return JSON.parse(readFileSync(path, "utf8")) as T;
}

/** Pacote importado por um especificador `@erp/...`: `@erp/shared/ui/EntryForm` → `@erp/shared`. */
function packageOf(specifier: string) {
  return specifier.split("/").slice(0, 2).join("/");
}

function imports(folder: string, problems: string[]) {
  const imported = new Set<string>();
  const src = join(folder, "src");
  for (const file of existsSync(src) ? sources(src) : []) {
    for (const [, specifier] of readFileSync(file, "utf8").matchAll(SPECIFIER)) {
      const shown = `${relative(folder, file).replaceAll("\\", "/")} importa ${specifier}`;
      if (specifier.startsWith(".") && relative(folder, resolve(dirname(file), specifier)).startsWith("..")) {
        problems.push(`D2: ${shown}, fora do pacote; use o pacote ${SCOPE}<nome>`);
      } else if (specifier.startsWith(SCOPE)) {
        const target = packageOf(specifier);
        imported.add(target);
        if (target !== SHARED && specifier !== target) problems.push(`D2: ${shown}; use só ${target}`);
      }
    }
  }
  return imported;
}

function difference(left: Set<string>, right: Set<string>) {
  return [...left].filter((item) => !right.has(item)).sort();
}

function packageProblems(root: string): string[] {
  const folder = join(root, "packages");
  const names = existsSync(folder)
    ? readdirSync(folder).filter((name) => existsSync(join(folder, name, "package.json")))
    : [];
  const problems: string[] = [];
  const declaredBy = new Map<string, Set<string>>();
  for (const name of names) {
    const path = join(folder, name);
    const manifest = json<Manifest>(join(path, "package.json"));
    const id = `${SCOPE}${name}`;
    if (manifest.name !== id) problems.push(`${name}: o nome do pacote é ${manifest.name}, e não ${id}`);
    const declared = new Set(Object.keys(manifest.dependencies ?? {}).filter((dep) => dep.startsWith(SCOPE)));
    declaredBy.set(id, declared);
    const imported = imports(path, problems);
    for (const dep of difference(declared, imported)) problems.push(`D5: ${id} declara ${dep} e não o importa`);
    for (const dep of difference(imported, declared)) problems.push(`D5: ${id} importa ${dep} sem declarar`);
    const tsconfig = json<{ references?: { path: string }[] }>(join(path, "tsconfig.json"));
    const referenced = new Set((tsconfig.references ?? []).map((ref) => `${SCOPE}${ref.path.replace("../", "")}`));
    for (const dep of difference(declared, referenced)) problems.push(`D5: ${id} não referencia ${dep} no tsconfig`);
    for (const dep of difference(referenced, declared)) problems.push(`D5: ${id} referencia ${dep} sem declarar`);
    if (id === SHARED && declared.size > 0) problems.push(`D1: ${SHARED} não depende de pacote nenhum`);
    if (declared.has(APP)) problems.push(`D4: ${id} depende de ${APP}; só o shell junta os contextos`);
    if (id !== SHARED && id !== APP && JSON.stringify(manifest.exports) !== JSON.stringify({ ".": "./src/index.ts" })) {
      problems.push(`${id}: o contexto exporta só { ".": "./src/index.ts" }`);
    }
  }
  const app = declaredBy.get(APP);
  if (app) {
    for (const id of difference(new Set(declaredBy.keys()), app)) {
      if (id !== APP) problems.push(`D4: ${APP} não depende de ${id}`);
    }
  }
  return problems;
}

/**
 * O `@erp/shared` guarda o que mais de um pacote usa (ou o próprio `shared`): módulo com um só pacote usuário mora
 * nele. A folha de estilo global, que só o shell importa, não é módulo.
 */
function loneModules(root: string): string[] {
  const folder = join(root, "packages");
  const shared = join(folder, "shared", "src");
  const users = new Map(sources(shared).map((file) => [file, new Set<string>()]));
  for (const name of readdirSync(folder)) {
    const src = join(folder, name, "src");
    for (const file of existsSync(src) ? sources(src) : []) {
      for (const [, specifier] of readFileSync(file, "utf8").matchAll(SPECIFIER)) {
        let base = "";
        if (specifier.startsWith(`${SHARED}/`)) base = join(shared, specifier.slice(SHARED.length + 1));
        else if (name === "shared" && specifier.startsWith(".")) base = resolve(dirname(file), specifier);
        for (const end of [".ts", ".tsx", ".d.ts"]) users.get(base + end)?.add(name);
      }
    }
  }
  return [...users].flatMap(([file, names]) => {
    const [only] = names;
    if (names.size !== 1 || only === "shared") return [];
    const module = relative(shared, file).replaceAll("\\", "/");
    return [`D6: ${SHARED} tem ${module}, que só ${SCOPE}${only} usa; o módulo volta ao pacote dele`];
  });
}

const frontend = resolve(import.meta.dirname, "..");

describe("pacotes do front", () => {
  it("seguem D1 a D5", () => {
    expect(packageProblems(frontend)).toEqual([]);
  });

  it("D6: nenhum módulo do shared tem um só pacote usuário", () => {
    expect(loneModules(frontend)).toEqual([]);
  });
});

describe("casos negativos do grafo de pacotes", () => {
  let root = "";

  afterEach(() => rmSync(root, { recursive: true, force: true }));

  function write(path: string, content: string) {
    mkdirSync(dirname(path), { recursive: true });
    writeFileSync(path, content);
  }

  /** Pacote temporário: dependências declaradas, arquivos de `src/` e, se não informadas, referências iguais. */
  function pack(name: string, deps: string[], files: Record<string, string>, references = deps) {
    const folder = join(root, "packages", name);
    const exports = name === "shared" || name === "app" ? undefined : { ".": "./src/index.ts" };
    const dependencies = Object.fromEntries(deps.map((dep) => [`${SCOPE}${dep}`, "*"]));
    write(join(folder, "package.json"), JSON.stringify({ name: `${SCOPE}${name}`, dependencies, exports }));
    write(
      join(folder, "tsconfig.json"),
      JSON.stringify({ references: references.map((dep) => ({ path: `../${dep}` })) }),
    );
    for (const [file, content] of Object.entries(files)) write(join(folder, "src", file), content);
  }

  function fixture() {
    root = mkdtempSync(join(tmpdir(), "package-graph-"));
    pack("shared", [], { "ui/Line.tsx": "export const Line = 1;" });
    pack("costs", ["shared"], { "index.ts": 'export * from "./domain/pricing";\nimport "@erp/shared/ui/Line";' });
  }

  it("aceita o grafo válido", () => {
    fixture();
    pack("sales", ["costs", "shared"], {
      "index.ts": 'import { a } from "@erp/costs";\nimport "@erp/shared/ui/Line";',
    });
    pack("app", ["costs", "sales", "shared"], {
      "main.tsx": 'import "@erp/costs";\nimport "@erp/sales";\nimport "@erp/shared/x";',
    });
    expect(packageProblems(root)).toEqual([]);
  });

  it("D1: shared não depende de contexto", () => {
    fixture();
    pack("shared", ["costs"], { "index.ts": 'import "@erp/costs";' });
    expect(packageProblems(root)).toContain("D1: @erp/shared não depende de pacote nenhum");
  });

  it("D2: import do interior de outro contexto, pelo pacote ou por caminho relativo", () => {
    fixture();
    pack("sales", ["costs"], {
      "index.ts": 'import { a } from "@erp/costs/domain/pricing";',
      "api.ts": 'import { b } from "../../costs/src/domain/pricing";',
    });
    expect(packageProblems(root)).toEqual([
      "D2: src/api.ts importa ../../costs/src/domain/pricing, fora do pacote; use o pacote @erp/<nome>",
      "D2: src/index.ts importa @erp/costs/domain/pricing; use só @erp/costs",
    ]);
  });

  it("D4: contexto não depende do shell, e o shell depende de todos", () => {
    fixture();
    pack("sales", ["app"], { "index.ts": 'import "@erp/app";' });
    pack("app", ["shared"], { "main.tsx": 'import "@erp/shared/x";' });
    expect(packageProblems(root)).toEqual([
      "D4: @erp/sales depende de @erp/app; só o shell junta os contextos",
      "D4: @erp/app não depende de @erp/costs",
      "D4: @erp/app não depende de @erp/sales",
    ]);
  });

  it("D5: dependência declarada é a importada, e o tsconfig referencia as mesmas", () => {
    fixture();
    pack("sales", ["costs"], { "index.ts": 'import "@erp/shared/ui/Line";' }, ["shared"]);
    expect(packageProblems(root)).toEqual([
      "D5: @erp/sales declara @erp/costs e não o importa",
      "D5: @erp/sales importa @erp/shared sem declarar",
      "D5: @erp/sales não referencia @erp/costs no tsconfig",
      "D5: @erp/sales referencia @erp/shared sem declarar",
    ]);
  });

  it("D6: módulo do shared usado por um pacote só é reprovado; o de dois, ou usado dentro do shared, fica", () => {
    fixture();
    expect(loneModules(root)).toEqual([
      "D6: @erp/shared tem ui/Line.tsx, que só @erp/costs usa; o módulo volta ao pacote dele",
    ]);
    pack("sales", ["shared"], { "index.ts": 'import "@erp/shared/ui/Line";' });
    pack("shared", [], {
      "ui/Line.tsx": "export const Line = 1;",
      "ui/Base.ts": "export const Base = 1;",
      "ui/Box.tsx": 'import "./Base";',
    });
    expect(loneModules(root)).toEqual([]);
  });

  it("o contexto exporta só o index.ts, com o nome da pasta", () => {
    fixture();
    write(
      join(root, "packages/sales/package.json"),
      JSON.stringify({ name: "@erp/vendas", exports: { "./*": "./src/*" } }),
    );
    write(join(root, "packages/sales/tsconfig.json"), "{}");
    expect(packageProblems(root)).toEqual([
      "sales: o nome do pacote é @erp/vendas, e não @erp/sales",
      '@erp/sales: o contexto exporta só { ".": "./src/index.ts" }',
    ]);
  });
});
