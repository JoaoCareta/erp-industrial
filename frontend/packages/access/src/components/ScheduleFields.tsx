import React, { useId, useState } from "react";
import { formatDate, todayIn } from "@erp/shared/format/dates";
import { useTimeZone } from "@erp/shared/session/PlantSession";
import { IntegerInput } from "@erp/shared/ui/IntegerInput";
import {
  blocked,
  BREAK_MAX,
  draftOf,
  FIRST_DAY,
  scheduleOf,
  scheduleProblems,
  scheduleSummary,
  STATIONS_MAX,
  toggledDay,
  weekDays,
  withRow,
  type Schedule,
  type ScheduleDraft,
  type ShiftProblem,
  type ShiftRow,
} from "../domain/schedule";

/**
 * O bloco do horário em edição. Só vai no pedido o que foi mexido ([input]): salvar a equipe por outro motivo não grava o
 * horário de novo, e quem abre e fecha uma linha numa equipe sem horário não cria um vazio.
 */
export function useSchedule(current: Schedule | null | undefined, tried: boolean) {
  const today = todayIn(useTimeZone());
  const [draft, setDraft] = useState(() => draftOf(current, today));
  const [touched, setTouched] = useState(false);
  const edited = touched && (draft.rows.length > 0 || !!current?.shifts.length);
  const problems = scheduleProblems(draft, today);
  return {
    draft,
    today,
    current,
    refused: edited && blocked(problems),
    problems: tried && edited ? problems : null,
    input: edited ? scheduleOf(draft) : undefined,
    change: (next: ScheduleDraft) => {
      setTouched(true);
      setDraft(next);
    },
  };
}

type State = ReturnType<typeof useSchedule>;
type RowProps = { row: ShiftRow; title: string; problem?: ShiftProblem; change: (row: ShiftRow) => void };

function ShiftFields({ row, title, problem, change, remove }: Readonly<RowProps & { remove: () => void }>) {
  const invalid = (field: ShiftProblem["field"]) => problem?.field === field || undefined;
  const explanation = useId();
  const time = (field: "start" | "end", label: string) => (
    <label>
      {label}
      <input
        type="time"
        value={row[field]}
        aria-invalid={invalid(field)}
        onChange={(e) => change({ ...row, [field]: e.target.value })}
      />
    </label>
  );
  return (
    <fieldset aria-label={title} aria-describedby={problem ? explanation : undefined}>
      <div className="ua-shift">
        <div>
          <span className="ua-shift-title">Dias</span>
          <div className="ua-shift-days">
            {weekDays.map(({ name, day }) => (
              <label key={day}>
                <input
                  type="checkbox"
                  checked={row.days.includes(day)}
                  aria-invalid={invalid("days")}
                  onChange={() => change({ ...row, days: toggledDay(row.days, day) })}
                />
                {name}
              </label>
            ))}
          </div>
        </div>
        {time("start", "Entrada")}
        {time("end", "Saída")}
        <div>
          <IntegerInput
            label="Intervalo (min)"
            min={0}
            max={BREAK_MAX}
            value={row.breakMinutes}
            onInteger={(breakMinutes) => change({ ...row, breakMinutes })}
            aria-invalid={invalid("breakMinutes")}
          />
        </div>
        <button type="button" aria-label={"Remover " + title.toLowerCase()} onClick={remove}>
          Remover
        </button>
      </div>
      {problem && (
        <span id={explanation} role="alert" className="ua-field-error">
          {problem.text}
        </span>
      )}
    </fieldset>
  );
}

/** Postos e data: só com horário na tela ou para encerrar o que está em vigor. */
function ScheduleReach({ state }: Readonly<{ state: State }>) {
  const { draft, problems, change, today } = state;
  return (
    <div className="ua-grid">
      {draft.rows.length > 0 && (
        <div>
          <IntegerInput
            label="Postos ao mesmo tempo"
            min={1}
            max={STATIONS_MAX}
            value={draft.stations}
            onInteger={(stations) => change({ ...draft, stations })}
            aria-invalid={!!problems?.stations || undefined}
          />
          {problems?.stations && (
            <span role="alert" className="ua-field-error">
              {problems.stations}
            </span>
          )}
          <small>
            Quantas pessoas ou máquinas produzem ao mesmo tempo. Com uma máquina de corte, é 1, mesmo com 3 pessoas na
            equipe.
          </small>
        </div>
      )}
      <div>
        <label>
          {"Vale desde"}
          <input
            type="date"
            min={FIRST_DAY}
            max={today}
            value={draft.since}
            aria-invalid={!!problems?.since || undefined}
            onChange={(e) => change({ ...draft, since: e.target.value })}
          />
        </label>
        {problems?.since && (
          <span role="alert" className="ua-field-error">
            {problems.since}
          </span>
        )}
      </div>
    </div>
  );
}

/** Os dias, a entrada, a saída e o intervalo da equipe, com que a Produtividade compara o que o setor produziu. */
export function ScheduleFields({ state }: Readonly<{ state: State }>) {
  const { draft, problems, current, change, refused } = state;
  const inForce = !!current?.shifts.length;
  const replace = (next: ShiftRow) =>
    change({ ...draft, rows: draft.rows.map((row) => (row.key === next.key ? next : row)) });
  return (
    <fieldset className="ua-block">
      <legend>Horário de trabalho</legend>
      <p className="ua-hint">
        A Produtividade compara o que o setor produziu com as horas das equipes dele. O horário vale da data em
        &quot;Vale desde&quot; em diante; os dias anteriores não mudam.
        {inForce && ` O atual vale desde ${formatDate(current.since)}.`}
      </p>
      {draft.rows.map((row, index) => (
        <ShiftFields
          key={row.key}
          row={row}
          title={`Horário ${index + 1}`}
          problem={problems?.rows.get(row.key)}
          change={replace}
          remove={() => change({ ...draft, rows: draft.rows.filter((other) => other.key !== row.key) })}
        />
      ))}
      {!draft.rows.length && (
        <p>{inForce ? "Sem horário, a equipe deixa de contar horas na data abaixo." : "Sem horário cadastrado."}</p>
      )}
      <div className="ua-tools">
        <button type="button" onClick={() => change(withRow(draft))}>
          Adicionar horário
        </button>
      </div>
      {(draft.rows.length > 0 || inForce) && <ScheduleReach state={state} />}
      {draft.rows.length > 0 && !refused && <strong>{scheduleSummary(scheduleOf(draft))[0]}</strong>}
    </fieldset>
  );
}
