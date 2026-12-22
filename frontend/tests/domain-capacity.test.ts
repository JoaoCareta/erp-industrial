import { expect, test } from "vitest";
import { capacityGroups, limitingText, type AssemblyCapacity } from "../packages/dashboard/src/domain/capacity";

const row = (productId: string, version: number, kits: number): AssemblyCapacity => ({
  productId,
  productName: productId,
  version,
  kits,
  limitingParts: [],
});

test("à vista fica a versão mais nova com peças; o zerado e as versões antigas vão para os grupos deles", () => {
  const rows = [row("vila", 3, 0), row("vila", 2, 7), row("arvore", 1, 4), row("casa", 10, 2), row("casa", 9, 0)];
  const { ready, empty, older } = capacityGroups(rows);
  const names = (list: AssemblyCapacity[]) => list.map((r) => r.productId + r.version);
  expect(names(ready)).toEqual(["arvore1", "casa10"]);
  expect(names(empty)).toEqual(["vila3"]);
  expect(names(older)).toEqual(["vila2", "casa9"]);
  // Nenhuma ficha some: os três grupos somam a lista do servidor.
  expect(ready.length + empty.length + older.length).toBe(rows.length);
});

test("os componentes limitantes saem numa linha, com a montagem final sem os colchetes", () => {
  expect(limitingText(["Roda", "  [ Montagem   Final ]  ", "[montagem final]"])).toBe(
    "Roda, Montagem final, Montagem final",
  );
  const no = ["[montagem final] x", "x[montagem final]", "[montagemfinal]", "montagem final", "[montagem final"];
  expect(limitingText(no)).toBe(no.join(", "));
  expect(limitingText([])).toBe("—");
});
