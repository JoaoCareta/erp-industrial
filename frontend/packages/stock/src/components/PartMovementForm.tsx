import React from "react";
import { textLimits } from "@erp/shared/domain/textLimits";
import { useApi, usePermission } from "@erp/shared/session/PlantSession";
import { EntryForm, type EntryField } from "@erp/shared/ui/EntryForm";
import { movePart, type PartDetail, type PartMoveBody } from "../api";
import { currentPlace, describeMove, FREE_PARTS, lossOrigins, movesAt, type Place } from "../domain/partMovements";
import { freeAt, READY, stageOf, stageOptions } from "../domain/partStages";

type Values = Record<string, string>;
type Props = { partId: string; part: PartDetail; done: () => void };

/** O que dizer enquanto não há de onde a peça sai: falta escolher, ou a OS escolhida ([left]) já não a guarda. */
function originHint(left: boolean, sent: boolean): string {
  if (!left) return "Escolha de onde a peça saiu: das livres ou da OS que a guarda.";
  if (sent) return "Envio sem resposta: a peça sai da OS escolhida nele.";
  return "A OS escolhida não guarda mais a peça: escolha de novo de onde ela saiu.";
}

/**
 * Lançamento manual de uma peça, na pronta ou numa etapa; a chave do comando é por peça, para um envio pendente não ir para
 * outra. O custo unitário aparece só no inventário inicial e só para quem vê custos; vazio, entra sem custo. A perda da pronta que
 * uma OS guarda pede de onde a peça saiu: das livres ou de uma das OS.
 */
export function PartMovementForm({ partId, part, done }: Readonly<Props>) {
  const api = useApi();
  const administrator = usePermission("admin.open");
  /** A pronta perdida enquanto alguma OS a guarda: quem lança diz de onde ela saiu. */
  const asksOrigin = (values: Values) =>
    values.kind === "loss" && stageOf(values.stage) === null && (part.holders.length > 0 || left(values));
  const holder = (values: Values) => part.holders.find((h) => h.orderId === values.origin);
  /** A OS escolhida que deixou de guardar a peça, vista ao reler a ficha ou num envio sem resposta. */
  const left = (values: Values) => !!values.origin && values.origin !== FREE_PARTS && !holder(values);
  const at = (values: Values): Place => ({
    free: freeAt(part, stageOf(values.stage)),
    holder: asksOrigin(values) ? holder(values) : undefined,
  });
  const undecided = (values: Values) => asksOrigin(values) && (!values.origin || left(values));
  const preview = (values: Values, submitted?: Values) =>
    undecided(values)
      ? originHint(left(values), !!submitted)
      : describeMove(values.kind ?? "", at(values), Number(values.quantity));
  const fields = (values: Values): EntryField[] => [
    { name: "stage", label: "Etapa", options: stageOptions(part.stageNames), defaultValue: READY },
    { name: "kind", label: "Operação", options: movesAt(stageOf(values.stage), administrator) },
    ...(asksOrigin(values)
      ? [
          {
            name: "origin",
            label: "De onde a peça saiu",
            options: [
              ...lossOrigins(part.free, part.holders),
              ...(left(values) ? [{ value: values.origin ?? "", label: "OS que não guarda mais a peça" }] : []),
            ],
            whenMissing: FREE_PARTS,
          },
        ]
      : []),
    { name: "quantity", label: "Quantidade de peças", kind: "integer", min: "1" },
    ...(part.showsCosts && values.kind === "opening"
      ? [{ name: "unitCost", label: "Custo unitário (R$)", kind: "decimal" as const, optional: true }]
      : []),
    { name: "reason", label: "Motivo", maxLength: textLimits.note },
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
      blocked={(v) => asksOrigin(v) && left(v)}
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
