import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { expect, test } from "vitest";
import type { AccessModule } from "../packages/access/src/domain/administration";
import { historyLabel, historyResult } from "../packages/access/src/domain/history";

/** Chaves que o servidor grava em `access_audit.action`: as enums do Acesso com chave pontuada. */
function auditedActions() {
  return [
    "platform/access/src/main/kotlin/erp/access/domain/AuditAction.kt",
    "platform/access-api/src/main/kotlin/erp/access/api/Authorization.kt",
  ]
    .map((file) => readFileSync(resolve(__dirname, "../..", file), "utf8"))
    .flatMap((kotlin) => [...kotlin.matchAll(/^\s+[A-Z_]+\("([a-z-]+(?:\.[a-z-]+)+)"\),\r?$/gm)].map((m) => m[1]));
}

test("toda ação gravada no histórico de acessos tem rótulo legível, sem repetir", () => {
  const actions = auditedActions();
  expect(actions).toContain("account.password.reset");
  expect(actions).toContain("costs.estimate.correct");
  expect(actions).toContain("engineering.catalog.remove");
  const labels = actions.map((action) => historyLabel(action, []));
  expect(actions.filter((action, i) => !labels[i] || labels[i] === action)).toEqual([]);
  expect(new Set(labels).size).toBe(labels.length);
});

test("rótulo do histórico: próprio, do catálogo de permissões ou da ação antiga", () => {
  const modules: AccessModule[] = [
    {
      id: "kanban",
      name: "Kanban",
      actions: [{ key: "kanban.read", label: "Consultar" }],
      fields: [{ key: "kanban.cost", label: "Custo" }],
    },
  ];
  expect(historyLabel("account.create", modules)).toBe("Cadastrou usuário");
  expect(historyLabel("kanban.read", modules)).toBe("Kanban · Consultar");
  expect(historyLabel("kanban.cost", modules)).toBe("Kanban · Custo");
  expect(historyLabel("production.release", modules)).toBe("Liberar OS");
  expect(historyLabel("x.y", modules)).toBe("x.y");
});

test("resultado do histórico soma as negativas repetidas", () => {
  expect(historyResult("allowed", 1)).toBe("Permitido");
  expect(historyResult("allowed", 3)).toBe("Permitido");
  expect(historyResult("denied", 1)).toBe("Negado");
  expect(historyResult("denied", 12)).toBe("Negado (12 vezes)");
});
