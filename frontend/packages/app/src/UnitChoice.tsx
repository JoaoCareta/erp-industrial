import React from "react";
import type { Plant } from "@erp/shared/session/PlantSession";

/** A conta que entrou e as unidades liberadas para ela. */
export type Context = { accountId: string; units: Plant[] };

type Picker = { context: Context; selected: string; choose: (id: string) => void };

export function UnitPicker({ context, selected, choose }: Readonly<Picker>) {
  return (
    <label className="unit-picker">
      Trocar unidade{" "}
      <select value={selected} onChange={(e) => choose(e.target.value)}>
        <option value="" disabled>
          Escolha uma unidade
        </option>
        {context.units.map((p) => (
          <option key={p.id} value={p.id}>
            {p.name}
          </option>
        ))}
      </select>
    </label>
  );
}

/** A primeira escolha: um botão por unidade, com o nome dela. */
export function UnitChoices({ context, choose }: Readonly<Omit<Picker, "selected">>) {
  return (
    <div className="unit-choices">
      {context.units.map((unit) => (
        <button key={unit.id} type="button" onClick={() => choose(unit.id)}>
          {unit.name}
        </button>
      ))}
    </div>
  );
}

/** A conta sem unidade: diz quem entrou, para a pessoa pedir o acesso certo ou trocar de conta. */
export function NoUnit({ user, logout }: Readonly<{ user?: string; logout: () => void }>) {
  return (
    <>
      {user && (
        <p>
          Você entrou como <strong>{user}</strong>.
        </p>
      )}
      <p>Fale com o administrador para solicitar acesso.</p>
      <button type="button" onClick={logout}>
        Entrar com outra conta
      </button>
    </>
  );
}
