import React, { useEffect, useState } from "react";
import { ApiError, refusalDetail, unansweredText } from "@erp/shared/api/http";
import { useApi, useTimeZone } from "@erp/shared/session/PlantSession";
import { cancelStart, startStage } from "../api";
import type { Execution, StepProgress } from "../domain/execution";
import type { WorkTarget } from "../domain/kanban";
import { clockLine, idleStep, ownStart } from "../domain/starts";

/** O tempo correndo anda de minuto em minuto. */
const TICK_MS = 60_000;

const unconfirmed = "A confirmação não chegou. Consulte a etapa e tente de novo.";

type Props = {
  orderId: string;
  target: WorkTarget;
  step: StepProgress;
  update: (work: Execution) => void;
  reload: () => void;
  /** Iniciar é o passo de agora: o amarelo é dele, e não do apontamento pendente. */
  primary: boolean;
  /** A mensagem da tela: vazia ao começar; a recusa ou a falta de confirmação depois. */
  say: (error: string) => void;
};

/** A hora da máquina, de minuto em minuto. */
function useNow() {
  const [now, setNow] = useState(() => new Date());
  useEffect(() => {
    const timer = window.setInterval(() => setNow(new Date()), TICK_MS);
    return () => window.clearInterval(timer);
  }, []);
  return now;
}

/**
 * Início e fim da tarefa: "Iniciar etapa" grava a hora do servidor para a própria conta, e o apontamento seguinte fecha o tempo.
 * Com o início aberto, o tempo correndo, quem iniciou (com `board.data.people`) e "Cancelar início", também na etapa que zerou.
 * O tempo correndo é o relógio da parede, e o medido desconta o almoço e o fora do horário: a frase avisa a diferença (R23).
 * Nenhum dos dois reenvia sozinho: a chave do início some com ele, e reenviar depois criaria outro.
 */
export function StageClock({ orderId, target, step, update, reload, primary, say }: Readonly<Props>) {
  const api = useApi();
  const timeZone = useTimeZone();
  const now = useNow();
  const [busy, setBusy] = useState(false);
  const own = ownStart(step);
  async function run(call: () => Promise<Execution>) {
    setBusy(true);
    say("");
    try {
      update(await call());
    } catch (e) {
      const refused = e instanceof ApiError && e.refused;
      if (refused) reload();
      say(refused ? refusalDetail(e, unconfirmed) : unansweredText(e, unconfirmed));
    } finally {
      setBusy(false);
    }
  }
  if (own)
    return (
      <div className="task-clock" data-running>
        <div>
          <span className="order-label">Em andamento</span>
          <strong>{clockLine(own.since, now, timeZone)}</strong>
          <small>Almoço e fora do horário da equipe não contam no tempo medido.</small>
          {own.person && <span>{own.person}</span>}
        </div>
        <button type="button" disabled={busy} onClick={() => void run(() => cancelStart(api, orderId, own.id))}>
          Cancelar início
        </button>
        <p>O tempo para quando você registrar o apontamento.</p>
      </div>
    );
  if (target.finished || idleStep(step)) return null;
  return (
    <div className="task-clock">
      <button
        type="button"
        className={primary ? "order-action" : undefined}
        disabled={busy}
        onClick={() => void run(() => startStage(api, orderId, crypto.randomUUID(), target))}
      >
        Iniciar etapa
      </button>
      <p>Sem iniciar, informe no apontamento quanto tempo levou.</p>
    </div>
  );
}
