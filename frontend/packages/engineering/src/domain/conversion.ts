import type { components } from "@erp/shared/api/schema";
import { stageName } from "@erp/shared/navigation/routes";
import { itemAt } from "@erp/shared/domain/itemAt";
import { editPart, toPartSheet, withPartRoute, type EditablePart } from "./part";
import { minutesText } from "./cycle";
import { normalizeSteps, stepMinutes, type RouteSector } from "./sheet";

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
 * todos os itens mantidos diretos. A etapa sem setor entra no dos [sectors] com o nome dela, como no rascunho da peça.
 */
export const startConversion = (proposal: ConversionProposal, sectors: RouteSector[] = []): Conversion => ({
  version: proposal.version,
  parts: proposal.parts.map((part) => ({ proposal: part, route: 0, editor: editPart(part.sheet, sectors) })),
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
export const usesPublished = (part: ConvertingPart) => itemAt(routeOptions(part.proposal), part.route).published;

/** O roteiro em uma linha: as etapas com os minutos por peça (os antigos e os parâmetros de tempo). */
export const routeText = (sheet: ProposedSheet): string =>
  normalizeSteps(sheet.steps, sheet.stageMinutes, [])
    .map((step) => {
      const perPiece = stepMinutes(step);
      const name = stageName(step.name);
      return perPiece ? name + " " + minutesText(perPiece) : name;
    })
    .join(" → ");

/** Troca o roteiro da peça pelo de [routeOptions] na posição [route]; os insumos ficam. */
export function chooseRoute(part: ConvertingPart, route: number, sectors: RouteSector[] = []): ConvertingPart {
  const { sheet } = itemAt(routeOptions(part.proposal), route);
  return { ...part, route, editor: withPartRoute(part.editor, editPart(sheet, sectors).route) };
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
