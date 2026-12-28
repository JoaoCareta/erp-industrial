import React from "react";
import { useApi } from "@erp/shared/session/PlantSession";
import { EntryForm, type EntryField } from "@erp/shared/ui/EntryForm";
import { movePart, type PartDetail, type PartMoveBody } from "../api";
import { currentPlace, describeMove, movesAt } from "../domain/partMovements";
import { freeAt, READY, stageOf, stageOptions } from "../domain/partStages";

type Values = Record<string, string>;
type Props = { partId: string; part: PartDetail; done: () => void };

/**
 * Lançamento manual de uma peça, na pronta ou numa etapa; a chave do comando é por peça, para um envio pendente não ir para
 * outra. O custo unitário aparece só no inventário inicial e só para quem vê custos; vazio, entra sem custo.
 */
export function PartMovementForm({ partId, part, done }: Readonly<Props>) {
  const api = useApi();
  const at = (values: Values) => ({ free: freeAt(part, stageOf(values.stage)) });
  const fields = (values: Values): EntryField[] => [
    { name: "stage", label: "Etapa", options: stageOptions(part.stageNames), defaultValue: READY },
    { name: "kind", label: "Operação", options: movesAt(stageOf(values.stage)) },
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
      shown={{ after: "kind", label: "Peças estão em", value: (v) => currentPlace(v.kind ?? "", at(v)) }}
      preview={(v) => describeMove(v.kind ?? "", at(v), Number(v.quantity))}
      // O formulário já converteu `quantity` em número e o custo em decimal canônico.
      submit={(key, v) =>
        movePart(api, partId, key, {
          kind: v.kind as PartMoveBody["kind"],
          quantity: Number(v.quantity),
          reason: String(v.reason),
          stage: stageOf(String(v.stage)),
          unitCost: v.unitCost ? String(v.unitCost) : null,
        })
      }
      done={done}
    />
  );
}
