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

type FieldProps = { label: string; refusal?: string; marked?: boolean; children: (marks: Marks) => ReactNode };

/** O campo com o motivo da recusa logo abaixo; [marked]: recusado pelo servidor, que diz o motivo fora daqui. */
function Field({ label, refusal, marked = false, children }: Readonly<FieldProps>) {
  const id = useId();
  return (
    <span className="entry-field">
      <label>
        {label} {children({ "aria-invalid": refusal || marked ? true : undefined, "aria-describedby": refusal && id })}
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
  /** O servidor recusou o período: as duas datas ficam marcadas até uma delas mudar. */
  refused: boolean;
  edited: () => void;
  simulate: (query: URLSearchParams) => void;
};

/** O pedido da simulação: todas as recusas de uma vez, cada uma sob o seu campo, com o foco no primeiro. */
export function ReplenishmentForm({ materials, refused, edited, simulate }: Readonly<Props>) {
  const week = currentWeek(useTimeZone());
  const [refusals, setRefusals] = useState<Refusals>({});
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
      <Field label="De" refusal={refusals.from} marked={refused}>
        {(marks) => <input name="from" defaultValue={week.from} type="date" required {...marks} />}
      </Field>
      <Field label="Até" refusal={refusals.until} marked={refused}>
        {(marks) => <input name="until" defaultValue={week.until} type="date" required {...marks} />}
      </Field>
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
