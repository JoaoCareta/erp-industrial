import React, { useState, type ComponentProps } from "react";
import { cleanup, fireEvent, screen } from "@testing-library/react";
import { afterEach, describe, expect, test, vi } from "vitest";
import { Negotiation } from "../packages/costs/src/components/Negotiation";
import { CostForm } from "../packages/costs/src/components/SimulationForm";
import type { Offer } from "../packages/costs/src/domain/pricing";
import { useMaterialPrice } from "../packages/engineering/src/components/MaterialPriceField";
import { OutdatedProducts } from "../packages/engineering/src/components/OutdatedProducts";
import { OutsourcingPage } from "../packages/outsourcing/src/components/OutsourcingPage";
import { ClosureReview } from "../packages/production/src/components/ClosureReview";
import { OrderDetail } from "../packages/production/src/components/OrderDetail";
import { ShortageNotice } from "../packages/production/src/components/ShortageNotice";
import { SalesPage } from "../packages/sales/src";
import { ApiError } from "../packages/shared/src/api/http";
import type { Action } from "../packages/shared/src/session/PlantSession";
import { renderWithPlant } from "./support/renderWithPlant";
import { settled } from "./support/settled";
import { idleStage, receiptTotals } from "./support/production";

/** Falha de leitura aparece como falha, nunca como lista vazia, zero ou campo em branco. */
afterEach(() => {
  cleanup();
  sessionStorage.clear();
});

/** Responde pelo trecho do caminho, na ordem escrita; o que está em `failing` devolve 500 até sair de lá. */
function server(routes: [string, unknown][], ...failing: string[]) {
  const broken = new Set(failing);
  const api = vi.fn(async (path: string) => {
    const [part, answer] = routes.find(([route]) => path.includes(route)) ?? [path, []];
    if (broken.has(part)) throw new ApiError(500);
    return answer;
  });
  return { api, fix: () => broken.clear() };
}

const retry = async (times = 0) => {
  fireEvent.click(screen.getAllByRole("button", { name: "Tentar novamente" })[times]);
  await settled();
};
const type = (label: string, value: string) =>
  fireEvent.change(screen.getByLabelText(label, { exact: true }), { target: { value } });
const typed = (label: string) => (screen.getByLabelText(label, { exact: true }) as HTMLInputElement).value;

const shortage = [{ materialId: "mp", name: "Placa pintada", unitCode: "PL", quantity: "4", available: "0" }];
const sheet = { productId: "mp", code: "PP", name: "Placa pintada", version: 1, outputUnitCode: "PL" };

describe("faixa de falta", () => {
  test("sem ler as OS abertas, avisa e não oferece OS nova", async () => {
    const { api, fix } = server(
      [
        ["open", []],
        ["products", [sheet]],
      ],
      "open",
    );
    renderWithPlant(<ShortageNotice items={shortage} actions />, { api, actions: ["production.create"] });
    expect(await screen.findByText("Não foi possível conferir as OS abertas de Placa pintada.")).toBeTruthy();
    expect(screen.queryByRole("button", { name: /Criar/ })).toBeNull();
    fix();
    await retry();
    expect(screen.getByRole("button", { name: "Criar OS de produto intermediário (4 PL)" })).toBeTruthy();
  });

  test("sem ler as fichas publicadas, avisa", async () => {
    const { api } = server([["products", []]], "products");
    renderWithPlant(<ShortageNotice items={shortage} actions />, { api, actions: ["production.create"] });
    expect(await screen.findByText("Não foi possível carregar as fichas publicadas.")).toBeTruthy();
  });
});

const material = { materialId: "mdf", name: "Placa de MDF", unitCode: "PL", perKit: "0.30", required: "30" };
const order = {
  id: "o1",
  number: 19,
  productId: "toy",
  productCode: "CAR",
  productName: "Carrinho",
  quantity: 100,
  version: 1,
  status: "released",
  createdAt: "2026-11-27T12:30:00Z",
  releasedAt: "2026-11-27T14:00:00Z",
  materials: [material],
  pieces: [],
};
const consumption = { saving: null, excess: null, net: null, materials: [] };
const execution = { reports: [], materials: [], pieces: [] };
const closers: Action[] = ["production.read", "production.close"];

describe("OS", () => {
  const routes = (shown: object): [string, unknown][] => [
    ["/consumption", consumption],
    ["/execution", execution],
    ["/materials", []],
    ["finished-receipts", receiptTotals({ received: 0, remaining: 100, stock: 0 })],
    ["receipt-lines", []],
    ["production-orders/o1", shown],
  ];

  test("sem ler o consumo, o encerramento não abre com previsto zero", async () => {
    const { api, fix } = server(routes(order), "/consumption");
    renderWithPlant(<OrderDetail orderId="o1" />, { api, actions: closers });
    expect(await screen.findByText("Não foi possível carregar o consumo da OS para o encerramento.")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Encerrar OS" })).toBeNull();
    fix();
    await retry();
    expect(screen.getByRole("button", { name: "Encerrar OS" })).toBeTruthy();
  });

  test("sem ler o andamento, a OS sem material também avisa", async () => {
    const { api } = server(routes({ ...order, materials: [] }), "/execution");
    renderWithPlant(<OrderDetail orderId="o1" />, { api, actions: closers });
    expect(await screen.findByText("Não foi possível carregar os apontamentos da OS.")).toBeTruthy();
  });

  test("a releitura do consumo que falha depois do estorno não apaga o digitado no encerramento", async () => {
    const report = {
      requestId: "cut",
      pieceIndex: 0,
      stepIndex: 0,
      quantity: 40,
      lost: 0,
      consumption: [],
      actor: "Ana",
      occurredAt: "2026-11-27T15:00:00Z",
    };
    const step = { stepIndex: 0, name: "Corte", ...idleStage, completed: "40", available: "360" };
    const work = {
      orderId: "o1",
      materials: [],
      pieces: [{ pieceIndex: 0, name: "Roda", total: "400", steps: [step] }],
      reports: [report],
    };
    let failing = false;
    const api = vi.fn(async (path: string) => {
      if (path.includes("report-reversals")) return work;
      if (path.includes("/consumption")) {
        if (failing) throw new ApiError(500);
        return consumption;
      }
      if (path.includes("/execution")) return work;
      return routes(order).find(([part]) => path.includes(part))?.[1] ?? [];
    });
    renderWithPlant(<OrderDetail orderId="o1" />, { api, actions: [...closers, "production.correct"] });
    fireEvent.click(await screen.findByRole("button", { name: "Encerrar OS" }));
    type("Motivo do encerramento", "Fim do lote");
    failing = true;
    fireEvent.click(screen.getByRole("button", { name: "Estornar" }));
    fireEvent.click(await screen.findByRole("button", { name: "Estornar apontamento" }));
    await settled();
    expect(screen.getByText("Não foi possível carregar o consumo da OS para o encerramento.")).toBeTruthy();
    expect(screen.queryByRole("region", { name: "Encerramento da OS" })).toBeNull();
    failing = false;
    await retry();
    expect(screen.getByRole("region", { name: "Encerramento da OS" })).toBeTruthy();
    expect(typed("Motivo do encerramento")).toBe("Fim do lote");
  });

  test("com material, a falha do andamento aparece num aviso só", async () => {
    const { api } = server(routes(order), "/execution");
    renderWithPlant(<OrderDetail orderId="o1" />, { api, actions: closers });
    expect(await screen.findByText(/as reservas e o consumo dos materiais/)).toBeTruthy();
    expect(screen.queryByText("Não foi possível carregar os apontamentos da OS.")).toBeNull();
  });

  test("no rascunho, sem ler o disponível, avisa em vez de dizer que nada falta", async () => {
    const { api } = server(routes({ ...order, status: "draft", releasedAt: null }), "/materials");
    renderWithPlant(<OrderDetail orderId="o1" />, { api, actions: closers });
    expect(await screen.findByText("Não foi possível conferir a falta de materiais.")).toBeTruthy();
  });

  test("a conferência avisa o custo e o estoque que não vieram, sem apagar o digitado", async () => {
    const { api, fix } = server(
      [
        ["closure-cost", { total: "10.00", unitCosts: {}, service: "0.00" }],
        ["/materials", []],
      ],
      "closure-cost",
      "/materials",
    );
    const output = { materialId: "mp", name: "Placa pintada", unitCode: "PL" };
    const row = {
      materialId: "mdf",
      name: "MDF",
      unitCode: "PL",
      planned: "30",
      actual: "0",
      leftover: "30",
      loss: "",
    };
    const shown = { ...order, output } as unknown as ComponentProps<typeof ClosureReview>["order"];
    renderWithPlant(<ClosureReview order={shown} defaults={[row]} costs hidden={false} done={() => {}} />, {
      api,
      actions: closers,
    });
    expect(await screen.findByText("Não foi possível calcular o custo desta OS.")).toBeTruthy();
    expect(screen.getByText("Não foi possível conferir o estoque dos materiais.")).toBeTruthy();
    type("Motivo do encerramento", "Fim do lote");
    fix();
    await retry(1);
    await retry();
    expect(typed("Motivo do encerramento")).toBe("Fim do lote");
    expect(typed("Custo total apurado (R$)")).toBe("10,00");
    expect(screen.queryByRole("button", { name: "Tentar novamente" })).toBeNull();
  });
});

describe("cadastro e ficha", () => {
  test("os produtos desatualizados que não vieram aparecem como falha", async () => {
    const { api } = server([["", []]], "");
    renderWithPlant(<OutdatedProducts part="p1" run={async () => {}} />, { api });
    expect(await screen.findByText("Não foi possível conferir os produtos desatualizados.")).toBeTruthy();
  });

  function Price() {
    const editing = { id: "m1", value: { isIntermediateProduct: true } };
    const price = useMaterialPrice("material", "PL", editing as Parameters<typeof useMaterialPrice>[2]);
    return <>{price.field}</>;
  }

  test("o preço em uso e a ficha que não vieram avisam, e o digitado fica", async () => {
    const { api, fix } = server(
      [
        ["versions", []],
        ["", { priceInUse: null }],
      ],
      "versions",
      "",
    );
    renderWithPlant(<Price />, { api, actions: ["purchases.write"] });
    expect(await screen.findByText("Não foi possível carregar o preço em uso.")).toBeTruthy();
    expect(screen.getByText("Não foi possível conferir a ficha publicada deste produto intermediário.")).toBeTruthy();
    type("Preço por unidade (R$ por PL)", "5");
    fix();
    await retry(1);
    await retry();
    expect(typed("Preço por unidade (R$ por PL)")).toBe("5");
    expect(screen.queryByRole("button", { name: "Tentar novamente" })).toBeNull();
  });
});

describe("venda", () => {
  test("sem as taxas, avisa, não calcula o resumo e mantém o digitado ao tentar de novo", async () => {
    const balance = { physical: 30, reserved: 0, available: 30 };
    const rates = { commission: 1000, fixed: null, payment: null, tax: null };
    const { api, fix } = server(
      [
        ["sales/products", [{ productId: "p", name: "Vila", balance }]],
        ["sales/channels", [{ id: "store", name: "Loja" }]],
        ["terms", [{ productId: "p", channels: [{ id: "store", price: null, rates }] }]],
        ["sales", { items: [], next: null }],
      ],
      "terms",
    );
    renderWithPlant(<SalesPage />, { api, actions: ["sales.read", "sales.write"] });
    expect(await screen.findByText("Não foi possível carregar as taxas dos canais de venda.")).toBeTruthy();
    await screen.findByRole("option", { name: "Vila" });
    type("Produto", "p");
    type("Canal", "store");
    type("Preço unitário (R$)", "20");
    await settled();
    expect(screen.queryByText(/Líquido por unidade/)).toBeNull();
    fix();
    await retry();
    expect(typed("Preço unitário (R$)")).toBe("20");
    expect(screen.queryByText("Não foi possível carregar as taxas dos canais de venda.")).toBeNull();
  });
});

const product = { productId: "p", code: "P", name: "Vila", version: 1 };

describe("custo por unidade", () => {
  test("sem o R$/hora da fábrica, avisa e a nova tentativa não apaga o digitado", async () => {
    const { api, fix } = server(
      [
        ["stage-rates", { Corte: "30.00", Pintura: "40.00" }],
        ["stages", ["Corte", "Pintura"]],
        ["simulation", null],
      ],
      "stage-rates",
    );
    renderWithPlant(<CostForm product={product} quote={null} onCost={() => {}} ratesRevision={0} />, { api });
    expect(await screen.findByText("Não foi possível carregar o R$/hora da fábrica.")).toBeTruthy();
    type("R$/hora em Corte", "10");
    fix();
    await retry();
    expect(typed("R$/hora em Corte")).toBe("10");
    expect(typed("R$/hora em Pintura")).toBe("40,00");
    expect(screen.queryByRole("button", { name: "Tentar novamente" })).toBeNull();
  });
});

describe("releitura do R$/hora", () => {
  function Rates() {
    const [revision, setRevision] = useState(0);
    return (
      <>
        <button onClick={() => setRevision(1)}>Salvar R$/hora</button>
        <CostForm product={product} quote={null} onCost={() => {}} ratesRevision={revision} />
      </>
    );
  }

  test("a releitura que falha não apaga o campo nem o digitado", async () => {
    let failing = false;
    const api = vi.fn(async (path: string) => {
      if (path.includes("stage-rates")) {
        if (failing) throw new ApiError(500);
        return { Corte: "30.00" };
      }
      return path.includes("stages") ? ["Corte"] : null;
    });
    renderWithPlant(<Rates />, { api });
    await settled();
    type("R$/hora em Corte", "55");
    failing = true;
    fireEvent.click(screen.getByRole("button", { name: "Salvar R$/hora" }));
    expect(await screen.findByText("Não foi possível carregar o R$/hora da fábrica.")).toBeTruthy();
    expect(typed("R$/hora em Corte")).toBe("55");
  });
});

describe("negociação", () => {
  const channel = {
    id: "c",
    name: "Loja",
    active: true,
    ref: null,
    fixedOverride: null,
    rates: { commission: 1000, fixed: 0, payment: 0, tax: 0 },
  };
  function Deal({ mode }: Readonly<{ mode: Offer["mode"] }>) {
    const [offer, setOffer] = useState<Offer>({ mode, input: "20" });
    const props = { channel, product, offer, channels: [channel], canManage: false, busy: false } as object;
    const costing = { quote: { direct: "10.00" }, inputs: { method: "average", external: "0", stages: [] } };
    return (
      <Negotiation
        {...(props as ComponentProps<typeof Negotiation>)}
        costing={costing as unknown as ComponentProps<typeof Negotiation>["costing"]}
        changeOffer={setOffer}
        write={async () => {}}
      />
    );
  }
  const outcome = {
    fees: { commission: 200, fixed: 0, payment: 0, tax: 0 },
    total: 200,
    net: 800,
    margin: 4000,
  };

  test("sem as taxas do servidor, avisa e tenta de novo", async () => {
    const { api, fix } = server([["outcome", outcome]], "outcome");
    renderWithPlant(<Deal mode="price" />, { api });
    expect(await screen.findByText("Não foi possível calcular as taxas desta venda.")).toBeTruthy();
    fix();
    await retry();
    expect(screen.getByText("40,00% de margem sobre a venda")).toBeTruthy();
  });

  test("a falha ao calcular o preço não se confunde com a margem recusada", async () => {
    let status = 500;
    const api = vi.fn(async (path: string) => {
      if (path.includes("simulation")) throw new ApiError(status);
      return outcome;
    });
    renderWithPlant(<Deal mode="margin" />, { api });
    const calculate = screen.getByRole("button", { name: "Calcular preço" });
    fireEvent.click(calculate);
    expect(await screen.findByText("Não foi possível calcular o preço.")).toBeTruthy();
    expect(screen.queryByText(/Confira a margem desejada/)).toBeNull();
    // Sem permissão ou rota: não diz nada sobre a margem.
    for (const other of [403, 404]) {
      status = other;
      await retry();
      expect(screen.getByText("Não foi possível calcular o preço.")).toBeTruthy();
      expect(screen.queryByText(/Confira a margem desejada/)).toBeNull();
    }
    status = 400;
    await retry();
    expect(screen.getByText(/Confira a margem desejada/)).toBeTruthy();
    expect(screen.queryByText("Não foi possível calcular o preço.")).toBeNull();
  });
});

describe("terceiros", () => {
  test("a remessa avisa quando a lista de terceiros não veio", async () => {
    const { api } = server(
      [
        ["partners", []],
        ["orders", []],
        ["", { items: [], next: null }],
      ],
      "partners",
    );
    renderWithPlant(<OutsourcingPage />, { api, actions: ["outsourcing.write"] });
    fireEvent.click(screen.getByRole("button", { name: "Nova remessa" }));
    expect(await screen.findByText("Não foi possível carregar a lista de terceiros.")).toBeTruthy();
  });
});
