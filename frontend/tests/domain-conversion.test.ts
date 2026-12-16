import { describe, expect, test } from "vitest";
import { toJson } from "../packages/shared/src/api/http";
import {
  chooseRoute,
  conversionRequest,
  keepDirect,
  routeOptions,
  routeText,
  startConversion,
  usesPublished,
  type ConversionProposal,
} from "../packages/engineering/src/domain/conversion";

const named = (...names: string[]) => names.map((name) => ({ name }));
/** A etapa no editor e no pedido: o setor que a ficha antiga não tinha e os minutos antigos como "Tempo da etapa". */
const step = (name: string, minutes?: number) => ({
  name,
  sectorId: null,
  parameters: minutes ? [{ kind: "time", name: "Tempo da etapa", minutes }] : [],
});

/** A Vila no formato antigo: o Chalé com corte e montagem, que o Castelo pinta, e a Casinha só com corte. */
const cut = { kind: "time" as const, name: "Tempo de corte", minutes: 6.6, every: 66 };
const laser = { name: "Corte Laser", sectorId: null, parameters: [cut] };
const own = { inputs: [], steps: [laser, { name: "Montagem" }], stageMinutes: { Montagem: 0.666667 } };
const castle = { inputs: [], steps: named("Corte Laser", "Pintura"), stageMinutes: { Pintura: 6 } };
const proposal: ConversionProposal = {
  version: 7,
  parts: [
    {
      partId: "chale",
      name: "Chalé",
      quantity: 3,
      sheet: own,
      alternatives: [{ productId: "castelo", productName: "Castelo", version: 4, sheet: castle }],
    },
    {
      partId: "casinha",
      name: "Casinha",
      quantity: 2,
      sheet: { inputs: [], steps: named("Corte Laser") },
      alternatives: [],
    },
  ],
  materials: [
    { materialId: "caixa", code: "CX", name: "Caixa", unitCode: "CX", quantity: 1 },
    { materialId: "cola", code: "COLA", name: "Cola", unitCode: "KG", quantity: 0.01 },
  ],
};
const glue = {
  key: 1,
  materialId: "cola",
  unitId: "kg",
  perPiece: "0.01",
  step: "Montagem",
  yields: false,
};

describe("conversão para as fichas das peças", () => {
  test("começa pelo roteiro desta ficha em cada peça, sem insumos, com todos os itens mantidos diretos", () => {
    const conversion = startConversion(proposal);
    expect(conversion.version).toBe(7);
    expect(conversion.direct).toEqual(["caixa", "cola"]);
    const [chalet, house] = conversion.parts;
    expect([chalet.proposal, chalet.route, house.proposal, house.route]).toEqual([
      proposal.parts[0],
      0,
      proposal.parts[1],
      0,
    ]);
    // ADR 0016: o tempo antigo de 0,666667 min abre no editor com duas casas; o roteiro lado a lado o mostra inteiro.
    const steps = [laser, step("Montagem", 0.67)];
    expect(chalet.editor).toEqual({ route: { partId: "", quantity: 1, steps }, lines: [] });
  });

  test("os roteiros lado a lado: o desta ficha e os de outros produtos, com as etapas e os minutos", () => {
    expect(routeOptions(proposal.parts[0]).map((option) => option.label)).toEqual(["Desta ficha", "Castelo V4"]);
    expect(routeOptions(proposal.parts[1])).toEqual([
      { label: "Desta ficha", sheet: proposal.parts[1].sheet, published: false },
    ]);
    const cycle = { inputs: [], steps: [{ name: "Corte", parameters: [{ ...cut, minutes: 120, every: 474 }] }] };
    expect(routeText(cycle)).toBe("Corte 0,253165 min");
    expect(routeText(own)).toBe("Corte Laser 0,1 min → Montagem 0,666667 min");
    expect(routeText(castle)).toBe("Corte Laser → Pintura 6 min");
    expect(routeText(proposal.parts[1].sheet)).toBe("Corte Laser");
  });

  test("a etapa da ficha antiga, sem setor, entra no setor com o nome dela, também ao trocar de roteiro", () => {
    const sectors = ["Corte Laser", "Pintura"].map((name) => ({ id: name.toLowerCase(), name, parameters: [] }));
    const [chalet] = startConversion(proposal, sectors).parts;
    const found = ({ editor }: typeof chalet) => editor.route.steps.map((s) => s.sectorId);
    expect(found(chalet)).toEqual(["corte laser", null]);
    expect(found(chooseRoute(chalet, 1, sectors))).toEqual(["corte laser", "pintura"]);
  });

  test("escolher outro roteiro troca o roteiro e mantém os insumos; o insumo da etapa que saiu volta ao padrão", () => {
    const [chalet] = startConversion(proposal).parts;
    const withGlue = { ...chalet, editor: { ...chalet.editor, lines: [glue] } };
    const painted = chooseRoute(withGlue, 1);
    expect(painted.route).toBe(1);
    expect(painted.editor.route).toEqual({
      partId: "",
      quantity: 1,
      steps: [step("Corte Laser"), step("Pintura", 6)],
    });
    expect(painted.editor.lines).toEqual([{ ...glue, step: "" }]);
    const back = chooseRoute(painted, 0);
    expect([back.route, back.editor.route.steps]).toEqual([0, [laser, step("Montagem", 0.67)]]);
  });

  test("a ficha publicada da peça vem primeiro e é o padrão; escolhida, a peça fica fora do pedido e não ganha rascunho", () => {
    const publishedSheet = {
      inputs: [{ materialId: "cola", unitId: "kg", perPiece: 0.01 }],
      steps: named("Corte Laser"),
    };
    const withPublished = {
      ...proposal,
      parts: [{ ...proposal.parts[0], published: { version: 2, sheet: publishedSheet } }, proposal.parts[1]],
    };
    const options = routeOptions(withPublished.parts[0]);
    expect(options.map((option) => [option.label, option.published])).toEqual([
      ["Ficha publicada V2", true],
      ["Desta ficha", false],
      ["Castelo V4", false],
    ]);
    expect(options[0].sheet).toBe(publishedSheet);
    expect(routeOptions(proposal.parts[0]).map((option) => option.label)).toEqual(["Desta ficha", "Castelo V4"]);
    const conversion = startConversion(withPublished);
    const [chalet, house] = conversion.parts;
    expect([chalet.route, usesPublished(chalet), usesPublished(house)]).toEqual([0, true, false]);
    expect(Object.keys(conversionRequest(conversion).parts)).toEqual(["casinha"]);
    const own = chooseRoute(chalet, 1);
    expect([usesPublished(own), own.editor.route.steps]).toEqual([false, [laser, step("Montagem", 0.67)]]);
    expect(Object.keys(conversionRequest({ ...conversion, parts: [own, house] }).parts)).toEqual(["chale", "casinha"]);
  });

  test("o item direto fica no produto ou vai para as peças, sem repetir", () => {
    const conversion = startConversion(proposal);
    const distributed = keepDirect(conversion, "caixa", false);
    expect(distributed.direct).toEqual(["cola"]);
    expect(keepDirect(distributed, "caixa", true).direct).toEqual(["cola", "caixa"]);
    expect(keepDirect(conversion, "cola", true).direct).toEqual(["caixa", "cola"]);
    expect(distributed.parts).toBe(conversion.parts);
  });

  test("o pedido leva a ficha de cada peça pelo id e os itens mantidos; a recusa do editor diz de qual peça é", () => {
    const conversion = keepDirect(startConversion(proposal), "cola", false);
    const [chalet, house] = conversion.parts;
    const parts = [{ ...chalet, editor: { ...chalet.editor, lines: [glue] } }, house];
    expect(JSON.parse(toJson(conversionRequest({ ...conversion, parts })))).toEqual({
      version: 7,
      parts: {
        chale: {
          inputs: [{ materialId: "cola", unitId: "kg", perPiece: 0.01, step: "Montagem" }],
          steps: [laser, step("Montagem", 0.67)],
        },
        casinha: { inputs: [], steps: [step("Corte Laser")] },
      },
      direct: ["caixa"],
    });
    const wrong = [house, { ...chalet, editor: { ...chalet.editor, lines: [{ ...glue, perPiece: "0" }] } }];
    expect(() => conversionRequest({ ...conversion, parts: wrong })).toThrow(
      "Chalé: Insumo 1: informe a quantidade por peça com até 12 dígitos inteiros e 4 casas decimais.",
    );
  });
});
