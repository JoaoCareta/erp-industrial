import React from "react";
import { usePagedRead } from "../../shared/reads/usePagedRead";
import { useApi, usePermission } from "../../shared/session/PlantSession";
import { EntryForm } from "../../shared/ui/EntryForm";
import { ReadError } from "../../shared/ui/ReadError";
import { movePieces, planningPaths } from "../api";
import type { Part } from "../domain/assembly";
import {
  canReverse,
  currentPlace,
  describeMove,
  manualMoves,
  moveLabels,
  type PieceMove,
} from "../domain/pieceMovements";

export function PieceMovementForm({ parts, done }: Readonly<{ parts: Part[]; done: () => void }>) {
  const api = useApi();
  return (
    <EntryForm
      command="planning.pieces"
      label="Movimentar peças"
      fields={[
        { name: "partId", label: "Peça", options: parts.map((p) => ({ value: p.partId, label: p.name })) },
        { name: "kind", label: "Operação", options: manualMoves },
        { name: "quantity", label: "Quantidade de peças", kind: "integer", min: "1" },
        { name: "reason", label: "Motivo", maxLength: 500 },
      ]}
      shown={{
        after: "kind",
        label: "Peças estão em",
        value: (v) =>
          currentPlace(
            v.kind,
            parts.find((p) => p.partId === v.partId),
          ),
      }}
      preview={(v) =>
        describeMove(
          v.kind,
          parts.find((p) => p.partId === v.partId),
          Number(v.quantity),
        )
      }
      submit={(id, v) => movePieces(api, id, v)}
      done={done}
    />
  );
}

/** Movimentos de peças com estorno único e justificado. */
export function PieceMovements(props: Readonly<{ revision: number; refresh: () => void; parts?: Part[] }>) {
  const { revision, refresh, parts } = props;
  const api = useApi();
  const canWrite = usePermission("planning.write");
  // Com uma ficha escolhida, o servidor devolve só as peças dela, mostradas pelo nome; sem ficha, todos os movimentos.
  const path = parts?.length
    ? planningPaths.movements + "?parts=" + parts.map((p) => p.partId).join(",")
    : planningPaths.movements;
  const moves = usePagedRead<PieceMove>(api, path, revision);
  if (moves.items === "error") return <ReadError retry={moves.reload} />;
  if (!moves.items) return null;
  const name = (m: PieceMove) => parts?.find((p) => p.partId === m.partId)?.name;
  return (
    <>
      <ul>
        {moves.items.map((m) => (
          <li key={m.id}>
            {name(m) && name(m) + " · "}
            {moveLabels[m.kind]} · {m.quantity} · {m.reason}
            {canWrite && canReverse(m) && (
              <details>
                <summary>Estornar movimento</summary>
                <EntryForm
                  command={"planning.reverse:" + m.id}
                  label="Confirmar estorno"
                  fields={[{ name: "reason", label: "Motivo do estorno", maxLength: 500 }]}
                  submit={(id, v) =>
                    movePieces(api, id, {
                      ...v,
                      partId: m.partId,
                      kind: "reversal",
                      quantity: m.quantity,
                      origin: m.id,
                    })
                  }
                  done={refresh}
                />
              </details>
            )}
          </li>
        ))}
      </ul>
      {moves.nav}
    </>
  );
}
