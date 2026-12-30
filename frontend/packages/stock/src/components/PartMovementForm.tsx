import React from "react";
import { useApi } from "@erp/shared/session/PlantSession";
import { EntryForm, type EntryField } from "@erp/shared/ui/EntryForm";
import { movePart, type PartDetail, type PartMoveBody } from "../api";
import { currentPlace, describeMove, FREE_PARTS, lossOrigins, movesAt, type Place } from "../domain/partMovements";
import { freeAt, READY, stageOf, stageOptions } from "../domain/partStages";

type Values = Record<string, string>;
type Props = { partId: string; part: PartDetail; done: () => void };

/**
 * Lançamento manual de uma peça, na pronta ou numa etapa; a chave do comando é por peça, para um envio pendente não ir para
 * outra. O custo unitário aparece só no inventário inicial e só para quem vê custos; vazio, entra sem custo. A perda da pronta que
 * uma OS guarda pede de onde a peça saiu: das livres ou de uma das OS.
 */
export function PartMovementForm({ partId, part, done }: Readonly<Props>) {
  const api = useApi();
  /** A pronta perdida enquanto alguma OS a guarda: quem lança diz de onde ela saiu. */
  const asksOrigin = (values: Values) =>
    values.kind === "loss" && stageOf(values.stage) === null && part.holders.length > 0;
  const at = (values: Values): Place => ({
    free: freeAt(part, stageOf(values.stage)),
    holder: asksOrigin(values) ? part.holders.find((h) => h.orderId === values.origin) : undefined,
  });
  const undecided = (values: Values) => asksOrigin(values) && !values.origin;
  const preview = (values: Values) =>
    undecided(values)
      ? "Escolha de onde a peça saiu: das livres ou da OS que a guarda."
      : describeMove(values.kind ?? "", at(values), Number(values.quantity));
  const fields = (values: Values): EntryField[] => [
    { name: "stage", label: "Etapa", options: stageOptions(part.stageNames), defaultValue: READY },
    { name: "kind", label: "Operação", options: movesAt(stageOf(values.stage)) },
    ...(asksOrigin(values)
      ? [{ name: "origin", label: "De onde a peça saiu", options: lossOrigins(part.free, part.holders) }]
      : []),
    { name: "quantity", label: "Quantidade de peças", kind: "integer", min: "1" },
    ...(part.showsCosts && values.kind === "opening"
      ? [{ name: "unitCost", label: "Custo unitário (R$)", kind: "decimal" as const, optional: true }]
      : []),
    { name: "reason", label: "Motivo", maxLength: 500 },
  ];
  return (
    <EntryForm
      command={"stock.parts:" + partId}
      label="Lançar movimento"
      fields={fields}
      shown={{
        after: "kind",
        label: "Peças estão em",
        value: (v) => (undecided(v) ? "" : currentPlace(v.kind ?? "", at(v))),
      }}
      preview={preview}
      // O formulário já converteu `quantity` em número e o custo em decimal canônico.
      submit={(key, v) =>
        movePart(api, partId, key, {
          kind: v.kind as PartMoveBody["kind"],
          quantity: Number(v.quantity),
          reason: String(v.reason),
          stage: stageOf(String(v.stage)),
          unitCost: v.unitCost ? String(v.unitCost) : null,
          orderId: v.origin && v.origin !== FREE_PARTS ? String(v.origin) : null,
        })
      }
      done={done}
    />
  );
}
