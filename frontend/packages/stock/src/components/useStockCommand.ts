import { useEffect, useState } from "react";
import { unansweredText } from "@erp/shared/api/http";
import { useIdempotentCommand, type Outcome } from "@erp/shared/commands/useIdempotentCommand";
import { useApi, useCommandKey } from "@erp/shared/session/PlantSession";
import { sentence } from "@erp/shared/ui/entryValues";
import { sendStockIntent } from "../api";
import { parseStockIntent, type Balance, type Movement, type Operation } from "../domain/movements";

function outcomeNotice(outcome: Outcome<Balance>): string {
  switch (outcome.status) {
    case "confirmed":
      return "Movimento registrado.";
    case "refused":
      // Dia na fábrica, A1-25: o motivo do servidor vem sozinho, como frase; sem ele, o aviso genérico.
      return outcome.error.serverMessage
        ? sentence(outcome.error.serverMessage)
        : "O estoque mudou ou o lançamento foi recusado. Confira o extrato atualizado.";
    case "unconfirmed":
      return unansweredText(
        outcome.error,
        "Não foi possível confirmar o lançamento. Reenvie para verificar o resultado.",
      );
    default:
      return "";
  }
}

type Stock = { setValue: (balance: Balance) => void; refresh: () => void };

/**
 * Lançamento de estoque idempotente por material. Uma resposta perdida pode ter sido gravada: quando o
 * extrato do servidor mostra o mesmo `requestId`, a intenção pendente é descartada.
 */
export function useStockCommand(materialId: string, unitId: string, balance: Balance | null, stock: Stock) {
  const api = useApi();
  const command = useIdempotentCommand(useCommandKey("stock", materialId), parseStockIntent);
  const [notice, setNotice] = useState("");
  const [source, setSource] = useState<Movement | null>(null);
  const { pending, discard } = command;
  const confirmed = !!pending && !!balance?.movements.some((m) => m.requestId === pending.requestId);
  useEffect(() => {
    if (pending && confirmed) discard(pending);
  }, [confirmed, pending, discard]);

  async function send(operation: Operation) {
    setNotice("");
    const intent = pending ?? { ...operation, requestId: crypto.randomUUID() };
    const outcome = await command.submit(intent, (i) => sendStockIntent(api, materialId, unitId, i));
    if (outcome.status === "confirmed") stock.setValue(outcome.result);
    if (outcome.status === "refused") stock.refresh();
    if (outcome.status === "confirmed" || outcome.status === "refused") setSource(null);
    if (outcome.status !== "busy") setNotice(outcomeNotice(outcome));
  }
  const clear = () => setNotice("");
  return {
    open: confirmed ? null : pending,
    pending,
    busy: command.busy,
    notice,
    source,
    confirm: setSource,
    send,
    clear,
  };
}
