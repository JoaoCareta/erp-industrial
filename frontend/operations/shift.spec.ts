import { execFile } from "node:child_process";
import { randomUUID } from "node:crypto";
import { writeFile } from "node:fs/promises";
import { resolve } from "node:path";
import { promisify } from "node:util";
import { expect, test, type APIRequestContext, type APIResponse } from "@playwright/test";
import { addCatalogItem, countingUnit, loginToFactory } from "../e2e/catalog";
import { checkNotNull } from "../tests/support/checkNotNull";

const orders = "/api/units/eduk/production-orders";
const initialStock = 128;
const orderQuantity = 64;
const root = resolve("..");

async function json(response: APIResponse) {
  await expect(response, response.url()).toBeOK();
  return response.json();
}

async function releaseOrder(request: APIRequestContext, authorization: string) {
  const headers = { authorization };
  const prefix = randomUUID().slice(0, 8);
  const item = (kind: string, name: string, links: Record<string, string> = {}) =>
    addCatalogItem(request, authorization, kind, { code: prefix + kind, name, ...links });
  const productId = await item("product", "Produto do turno " + prefix);
  const partId = await item("part", "Peça do turno " + prefix);
  const unitId = await countingUnit(request, authorization, "PL", "Placa");
  const categoryId = await item("category", "Material do turno");
  const materialId = await item("material", "Placa do turno " + prefix, { categoryId, unitId });
  const stock = "/api/units/eduk/stock/materials/" + materialId;
  const openingId = randomUUID();
  await json(
    await request.put(stock + "/opening/" + openingId, { headers, data: { unitId, quantity: String(initialStock) } }),
  );
  const drafts = "/api/units/eduk/products/" + productId + "/drafts";
  const draft = await json(
    await request.post(drafts, {
      headers,
      data: {
        pieces: [{ partId, quantity: 1, steps: ["Corte", "Pintura"] }],
        materials: [{ materialId, unitId, quantity: "1" }],
      },
    }),
  );
  expect(
    await json(
      await request.post(drafts + "/" + draft.id + "/publication", { headers, data: { revision: draft.revision } }),
    ),
  ).toBe(1);
  const orderId = randomUUID();
  const order = orders + "/" + orderId;
  await json(await request.put(order, { headers, data: { productId, version: 1, quantity: orderQuantity } }));
  await json(await request.put(order + "/release", { headers }));
  return { order, orderId, materialId, stock, openingId };
}

type Order = Awaited<ReturnType<typeof releaseOrder>>;
type Movement = { requestId: string; kind: string; quantity: string; orderId: string | null; reportId: string | null };
type Report = { requestId: string };
type Operation = "kanban" | "cut" | "report";

function postCut(request: APIRequestContext, authorization: string, order: Order, reportId: string, origin = "") {
  return request.put(origin + order.order + "/reports/" + reportId, {
    headers: { authorization },
    data: {
      pieceIndex: 0,
      stepIndex: 0,
      quantity: 1,
      consumption: { materialId: order.materialId, quantity: "1" },
      minutes: 30,
    },
  });
}

async function reconcile(
  request: APIRequestContext,
  authorization: string,
  order: Order,
  reportIds: string[],
  origin = "",
) {
  const headers = { authorization };
  const balance = await json(await request.get(origin + order.stock, { headers }));
  const expected = reportIds.length;
  expect(balance).toMatchObject({
    physical: String(initialStock - expected),
    reserved: String(orderQuantity - expected),
    available: String(initialStock - orderQuantity),
  });
  const movements: Movement[] = balance.movements;
  expect(movements).toHaveLength(expected + 1);
  expect(movements).toContainEqual(
    expect.objectContaining({ requestId: order.openingId, kind: "opening", quantity: String(initialStock) }),
  );
  const consumed = movements.filter((movement) => movement.kind === "consumption");
  expect(consumed.map((movement) => movement.reportId).sort()).toEqual([...reportIds].sort());
  for (const movement of consumed) expect(movement).toMatchObject({ orderId: order.orderId, quantity: "-1" });
  const execution = await json(await request.get(origin + order.order + "/execution", { headers }));
  expect(execution.reports.map((report: Report) => report.requestId).sort()).toEqual([...reportIds].sort());
  expect(execution.materials).toMatchObject([
    { materialId: order.materialId, consumed: String(expected), remaining: String(orderQuantity - expected) },
  ]);
  expect(execution.pieces[0].steps[0]).toMatchObject({
    completed: String(expected),
    available: String(orderQuantity - expected),
  });
  return { balance, execution };
}

test("turno simultâneo reconcilia apontamentos e leituras do Kanban", async ({ page, request }) => {
  test.setTimeout(120_000);
  const authorization = await loginToFactory(page);
  const order = await releaseOrder(request, authorization);
  const samples: { operation: Operation; durationMs: number; ok: boolean }[] = [];
  const reportIds: string[] = [];
  const rounds = 10;
  const writers = 4;
  const readers = 2;
  // P5.6: mais leituras de 1 ano do Painel que vagas de relatório (3), para a fila do portão entrar na medição.
  const reporters = 4;
  const end = new Date(Date.now() + 86_400_000);
  const until = end.toISOString().slice(0, 10);
  end.setUTCFullYear(end.getUTCFullYear() - 1);
  const from = end.toISOString().slice(0, 10);
  const reports = [
    "/api/units/eduk/dashboard?from=" + from + "&until=" + until,
    "/api/units/eduk/dashboard/management/sales?from=" + from + "&until=" + until,
  ];
  const latencyBudgetMs = 5000;

  async function measure(operation: Operation, send: () => Promise<APIResponse>) {
    const start = performance.now();
    const sample = { operation, durationMs: 0, ok: false };
    try {
      const body = await json(await send());
      if (operation === "kanban") {
        const card = body.find((entry: { orderId: string }) => entry.orderId === order.orderId);
        expect(card).toBeDefined();
        const stage = card.pieces[0].steps[0];
        expect(Number(stage.available) + Number(stage.completed)).toBe(orderQuantity);
        expect(Number(stage.completed)).toBe(card.reports.length);
      }
      sample.ok = true;
    } finally {
      sample.durationMs = Math.round(performance.now() - start);
      samples.push(sample);
    }
  }

  let metrics: { operation: Operation; count: number; errors: number; p95Ms: number | null }[];
  try {
    for (let round = 0; round < rounds; round++) {
      const writes = Array.from({ length: writers }, () => {
        const id = randomUUID();
        reportIds.push(id);
        return measure("cut", () => postCut(request, authorization, order, id));
      });
      const reads = Array.from({ length: readers }, () =>
        measure("kanban", () => request.get(orders + "/kanban", { headers: { authorization } })),
      );
      const heavy = Array.from({ length: reporters }, (_, index) =>
        measure("report", () => request.get(reports[index % reports.length], { headers: { authorization } })),
      );
      const results = await Promise.allSettled([...writes, ...reads, ...heavy]);
      for (const result of results) if (result.status === "rejected") throw result.reason;
    }
    await reconcile(request, authorization, order, reportIds);
  } finally {
    metrics = (["kanban", "cut", "report"] as const).map((operation) => {
      const times = samples
        .filter((sample) => sample.operation === operation)
        .sort((a, b) => a.durationMs - b.durationMs);
      return {
        operation,
        count: times.length,
        errors: times.filter((sample) => !sample.ok).length,
        p95Ms: times[Math.ceil(times.length * 0.95) - 1]?.durationMs ?? null,
      };
    });
    await writeFile(
      resolve(root, "reports/shift-load.json"),
      JSON.stringify({ rounds, writers, readers, reporters, latencyBudgetMs, metrics }, null, 2),
    );
  }
  for (const metric of metrics) {
    expect(metric.count).toBe(rounds * { cut: writers, kanban: readers, report: reporters }[metric.operation]);
    expect(metric.errors).toBe(0);
    expect(metric.p95Ms, "p95 " + metric.operation).toBeLessThanOrEqual(latencyBudgetMs);
  }
});

test("restaura a OS parcial em MariaDB vazio e retoma o consumo sem duplicação", async ({ page, request }) => {
  test.setTimeout(240_000);
  const authorization = await loginToFactory(page);
  const order = await releaseOrder(request, authorization);
  const firstReport = randomUUID();
  await json(await postCut(request, authorization, order, firstReport));
  const before = await reconcile(request, authorization, order, [firstReport]);
  const { stdout } = await promisify(execFile)("python", ["scripts/restore_test_database.py"], {
    cwd: root,
    timeout: 180_000,
  });
  const copy = checkNotNull(stdout.trim().split(/\r?\n/).at(-1), "endereço da cópia");
  expect(copy).toMatch(/^https:\/\/127\.0\.0\.1:\d+$/);
  expect(await reconcile(request, authorization, order, [firstReport], copy)).toEqual(before);
  await json(await postCut(request, authorization, order, firstReport, copy));
  const next = randomUUID();
  await json(await postCut(request, authorization, order, next, copy));
  await reconcile(request, authorization, order, [firstReport, next], copy);
  expect(await reconcile(request, authorization, order, [firstReport])).toEqual(before);
});
