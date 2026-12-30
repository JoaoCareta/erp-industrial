import React, { useState } from "react";
import { refusalDetail, unansweredText } from "@erp/shared/api/http";
import { isKey, isRecord, isText } from "@erp/shared/commands/intent";
import { useIdempotentCommand } from "@erp/shared/commands/useIdempotentCommand";
import { textLimits } from "@erp/shared/domain/textLimits";
import { useApi, useCommandKey } from "@erp/shared/session/PlantSession";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";
import { sentence } from "@erp/shared/ui/entryValues";
import { movePart, type PartEntry } from "../api";
import { pieces } from "../domain/balances";
import { moveTitle } from "../domain/partMovements";

/** O texto precisa de algo além de espaços e cabe no limite do servidor; o navegador não corta o colado em silêncio. */
const REASON = String.raw`(?=[\s\S]*\S)[\s\S]{1,${textLimits.note}}`;

type Intent = { id: string; reason: string };
const parse = (raw: unknown): Intent | null =>
  isRecord(raw) && isKey(raw.id) && isText(raw.reason, textLimits.note) ? { id: raw.id, reason: raw.reason } : null;

/** [say] leva o resultado à tela da peça: estornado, o movimento perde este botão, e a mensagem precisa ficar. */
type Props = { partId: string; entry: PartEntry; done: () => void; say: (text: string, refusal?: boolean) => void };

/** Estorno de um lançamento de peças, com o motivo na mesma janela que o confirma. */
export function ReversePart({ partId, entry, done, say }: Readonly<Props>) {
  const api = useApi();
  const [asking, setAsking] = useState(false);
  const [reason, setReason] = useState("");
  const [missing, setMissing] = useState(false);
  const { pending, busy, submit } = useIdempotentCommand(useCommandKey("part-reversal", entry.id), parse);
  async function send(intent: Intent) {
    say("");
    const outcome = await submit(intent, ({ id, reason }) =>
      movePart(api, partId, id, {
        kind: "reversal",
        quantity: entry.quantity,
        reason,
        origin: entry.id,
        stage: entry.stage ?? null,
      }),
    );
    if (outcome.status === "unconfirmed")
      say(unansweredText(outcome.error, "Resultado pendente. Reenvie o estorno para consultar o mesmo pedido."));
    if (outcome.status === "refused")
      say("Estorno recusado. " + sentence(refusalDetail(outcome.error, "Confira o saldo e a permissão.")), true);
    if (outcome.status === "confirmed") say("Estorno registrado.");
    if (outcome.status === "confirmed" || outcome.status === "refused") done();
  }
  return (
    <>
      <button
        type="button"
        className="danger"
        disabled={busy}
        onClick={() => (pending ? void send(pending) : setAsking(true))}
      >
        {pending ? "Reenviar" : "Estornar"}
      </button>
      {asking && (
        <ConfirmDialog
          danger
          title={"Estornar " + pieces(entry.quantity) + "?"}
          confirm="Confirmar estorno"
          cancel="Manter lançamento"
          onConfirm={() => void send({ id: crypto.randomUUID(), reason })}
          close={() => setAsking(false)}
        >
          {moveTitle(entry)} · {entry.reason}. O saldo da peça volta ao que era antes deste lançamento.
          <label className="stock-reason">
            Motivo do estorno{" "}
            <input
              required
              pattern={REASON}
              value={reason}
              aria-invalid={missing}
              onChange={(e) => {
                setReason(e.target.value);
                setMissing(false);
              }}
              onInvalid={(e) => {
                e.preventDefault();
                e.currentTarget.focus();
                setMissing(true);
              }}
            />
            {missing && <span className="field-error">Informe o motivo, com até {textLimits.note} caracteres.</span>}
          </label>
        </ConfirmDialog>
      )}
    </>
  );
}
