import React, { useId, useState, type ReactNode } from "react";
import { currentWeek } from "@erp/shared/format/dates";
import { moneyValue } from "@erp/shared/format/money";
import { useTimeZone } from "@erp/shared/session/PlantSession";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { formText } from "@erp/shared/ui/forms";

type Refusals = Partial<Record<string, string>>;
type Marks = { "aria-invalid"?: true; "aria-describedby"?: string };

/** O que cada campo recusado diz; os demais campos são escolhas que sempre valem. */
const REFUSALS: Refusals = {
  material: "Escolha o material.",
  from: "Informe a data inicial.",
  until: "Informe a data final.",
  threshold: "Informe um número com até duas casas.",
};

const isField = (el: Element) => el instanceof HTMLInputElement || el instanceof HTMLSelectElement;

type FieldProps = { label: string; refusal?: string; reason?: string; children: (marks: Marks) => ReactNode };

/** O campo com o motivo da recusa logo abaixo; [reason]: o id do motivo que está fora dele, o do período. */
function Field({ label, refusal, reason, children }: Readonly<FieldProps>) {
  const id = useId();
  const described = refusal ? id : reason;
  return (
    <span className="entry-field">
      <label>
        {label} {children({ "aria-invalid": described ? true : undefined, "aria-describedby": described })}
      </label>
      {refusal && (
        <span id={id} className="field-error">
          {refusal}
        </span>
      )}
    </span>
  );
}

type Props = {
  materials: { id: string; name: string }[];
  /** O motivo do servidor para recusar o período: sai sob as duas datas, marcadas até uma delas mudar. */
  refused: string | null;
  edited: () => void;
  simulate: (query: URLSearchParams) => void;
};

/** O pedido da simulação: todas as recusas de uma vez, cada uma sob o seu campo, com o foco no primeiro. */
export function ReplenishmentForm({ materials, refused, edited, simulate }: Readonly<Props>) {
  const week = currentWeek(useTimeZone());
  const [refusals, setRefusals] = useState<Refusals>({});
  const id = useId();
  const reason = refused === null ? undefined : id;
  function send(form: HTMLFormElement) {
    const wrong = Array.from(form.elements)
      .filter(isField)
      .filter((field) => !field.validity.valid);
    setRefusals(Object.fromEntries(wrong.map(({ name }) => [name, REFUSALS[name]])));
    if (wrong.length) return wrong[0].focus();
    const data = new FormData(form);
    const query = new URLSearchParams(
      ["material", "from", "until", "basis"].map((name) => [name, formText(data, name)]),
    );
    const threshold = moneyValue(formText(data, "threshold"));
    if (threshold) query.set("threshold", threshold);
    simulate(query);
  }
  return (
    <form
      noValidate
      className="replenishment-form"
      data-calculates
      onChange={(e) => {
        const name = e.target instanceof Element ? e.target.getAttribute("name") : null;
        if (name) setRefusals({ ...refusals, [name]: undefined });
        edited();
      }}
      onSubmit={(e) => {
        e.preventDefault();
        send(e.currentTarget);
      }}
    >
      <Field label="Material" refusal={refusals.material}>
        {(marks) => (
          <select name="material" required {...marks}>
            <option value="">Selecione</option>
            {materials.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name}
              </option>
            ))}
          </select>
        )}
      </Field>
      <div className="replenishment-period">
        <Field label="De" refusal={refusals.from} reason={reason}>
          {(marks) => <input name="from" defaultValue={week.from} type="date" required {...marks} />}
        </Field>
        <Field label="Até" refusal={refusals.until} reason={reason}>
          {(marks) => <input name="until" defaultValue={week.until} type="date" required {...marks} />}
        </Field>
        {refused !== null && (
          <span id={id} role="alert" className="field-error">
            {refused}
          </span>
        )}
      </div>
      <Field label="Saldo de referência">
        {() => (
          <select name="basis" defaultValue="physical">
            <option value="available">Disponível</option>
            <option value="physical">Físico</option>
          </select>
        )}
      </Field>
      <Field label="Limite na unidade do material" refusal={refusals.threshold}>
        {(marks) => <AmountInput name="threshold" placeholder="Consumo do período" {...marks} />}
      </Field>
      <button type="submit">Simular reposição</button>
    </form>
  );
}
