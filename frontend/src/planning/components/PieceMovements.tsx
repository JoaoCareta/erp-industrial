import React from "react";
import { useRead } from "../../shared/reads/useRead";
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

export function PieceMovementForm({ parts, done }: { parts: Part[]; done: () => void }) {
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
export function PieceMovements(props: { revision: number; refresh: () => void; parts?: Part[] }) {
  const { revision, refresh, parts } = props;
  const api = useApi();
  const canWrite = usePermission("planning.write");
  const moves = useRead<PieceMove[]>(api, planningPaths.movements, revision);
  if (moves.value === "error") return <ReadError retry={moves.reload} />;
  if (!moves.value) return null;
  const all = moves.value;
  // Com uma ficha escolhida, o histórico mostra só as peças dela e pelo nome; sem ficha, todos os movimentos.
  const name = (m: PieceMove) => parts?.find((p) => p.partId === m.partId)?.name;
  const shown = parts?.length ? all.filter((m) => name(m)) : all;
  return (
    <ul>
      {shown.map((m) => (
        <li key={m.id}>
          {name(m) && name(m) + " · "}
          {moveLabels[m.kind]} · {m.quantity} · {m.reason}
          {canWrite && canReverse(m, all) && (
            <details>
              <summary>Estornar movimento</summary>
              <EntryForm
                command={"planning.reverse:" + m.id}
                label="Confirmar estorno"
                fields={[{ name: "reason", label: "Motivo do estorno", maxLength: 500 }]}
                submit={(id, v) =>
                  movePieces(api, id, { ...v, partId: m.partId, kind: "reversal", quantity: m.quantity, origin: m.id })
                }
                done={refresh}
              />
            </details>
          )}
        </li>
      ))}
    </ul>
  );
}
