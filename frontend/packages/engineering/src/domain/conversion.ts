import { counted } from "@erp/shared/domain/plural";
import type { components } from "@erp/shared/api/schema";
import { decimalFromNumber } from "@erp/shared/domain/decimal";
import { displayQuantity } from "@erp/shared/format/quantity";
import { editPart, toPartSheet, withPartRoute, type EditablePart } from "./part";
import { normalizeSteps, stepMinutes } from "./sheet";

/** A proposta da conversão do produto no formato antigo para as fichas das peças (composição, 4.7). */
export type ConversionProposal = components["schemas"]["ConversionProposal"];
export type PartProposal = components["schemas"]["PartProposal"];
type ProposedSheet = components["schemas"]["ProposedPartSheet"];

/** A peça na conversão: a proposta, o roteiro escolhido ([route], o índice em [routeOptions]) e a ficha no editor. */
export type ConvertingPart = { proposal: PartProposal; route: number; editor: EditablePart };
/** A conversão em edição: as peças e os itens diretos que ficam no produto ([direct]); os demais vão para as peças. */
export type Conversion = { version: number; parts: ConvertingPart[]; direct: string[] };

/**
 * Começa pela primeira opção de cada peça (a ficha publicada, se houver; senão o roteiro desta ficha, sem insumos) e com
 * todos os itens mantidos diretos.
 */
export const startConversion = (proposal: ConversionProposal): Conversion => ({
  version: proposal.version,
  parts: proposal.parts.map((part) => ({ proposal: part, route: 0, editor: editPart(part.sheet) })),
  direct: proposal.materials.map((material) => material.materialId),
});

/**
 * Os roteiros da peça lado a lado: a ficha publicada dela, quando há, primeiro e padrão (a peça é a mesma em qualquer
 * produto), o da linha desta ficha e os diferentes da mesma peça noutros produtos. Só a ficha publicada não ganha rascunho.
 */
export const routeOptions = (part: PartProposal) => [
  ...(part.published
    ? [{ label: "Ficha publicada V" + part.published.version, sheet: part.published.sheet, published: true }]
    : []),
  { label: "Desta ficha", sheet: part.sheet, published: false },
  ...part.alternatives.map((choice) => ({
    label: choice.productName + " V" + choice.version,
    sheet: choice.sheet,
    published: false,
  })),
];

/** A peça usa a ficha publicada dela: fica fora do pedido e não ganha rascunho. */
export const usesPublished = (part: ConvertingPart) => routeOptions(part.proposal)[part.route].published;

const minutes = (value: number) => displayQuantity(decimalFromNumber(value), "min");

/** O roteiro em uma linha: as etapas com os minutos por peça (os antigos e os parâmetros de tempo), a espessura e o corte. */
export function routeText(sheet: ProposedSheet): string {
  const steps = normalizeSteps(sheet.steps, sheet.stageMinutes, []).map((step) => {
    const perPiece = stepMinutes(step);
    return perPiece ? step.name + " " + minutes(perPiece) : step.name;
  });
  const cut = [
    sheet.thicknessMm && displayQuantity(decimalFromNumber(sheet.thicknessMm), "mm"),
    sheet.piecesPerPlate && counted(sheet.piecesPerPlate, "peça", "peças") + " por placa",
    sheet.minutesPerCut && minutes(sheet.minutesPerCut) + " por corte",
  ];
  return [steps.join(" → "), ...cut].filter(Boolean).join(" · ");
}

/** Troca o roteiro da peça pelo de [routeOptions] na posição [route]; os insumos ficam. */
export function chooseRoute(part: ConvertingPart, route: number): ConvertingPart {
  const { sheet } = routeOptions(part.proposal)[route];
  return { ...part, route, editor: withPartRoute(part.editor, editPart(sheet).route) };
}

/** Mantém o item no produto ou o tira, para entrar nos insumos de alguma peça. */
export function keepDirect(conversion: Conversion, materialId: string, keep: boolean): Conversion {
  const others = conversion.direct.filter((id) => id !== materialId);
  return { ...conversion, direct: keep ? [...others, materialId] : others };
}

/** O pedido: a ficha de cada peça que ganha rascunho, pelo id dela; a recusa do editor diz de qual peça é, entre as várias da conversão. */
export function conversionRequest(conversion: Conversion) {
  const parts = conversion.parts
    .filter((part) => !usesPublished(part))
    .map(({ proposal, editor }) => {
      try {
        return [proposal.partId, toPartSheet(editor)] as const;
      } catch (error) {
        throw new Error(proposal.name + ": " + (error as Error).message, { cause: error });
      }
    });
  return { version: conversion.version, parts: Object.fromEntries(parts), direct: conversion.direct };
}
