import React from "react";
import type { StatementFilter } from "../domain/statement";

type FilterProps = {
  filter: StatementFilter;
  names: string[];
  partner: React.RefObject<HTMLSelectElement | null>;
  set: (filter: StatementFilter) => void;
};

export function StatementFilters({ filter, names, partner, set }: Readonly<FilterProps>) {
  // O período que o servidor recusa fica marcado junto do motivo.
  const inverted = filter.from !== "" && filter.until !== "" && filter.from > filter.until;
  const date = (label: string, name: "from" | "until") => (
    <label>
      {label}{" "}
      <input
        type="date"
        aria-invalid={inverted}
        value={filter[name]}
        onChange={(e) => set({ ...filter, [name]: e.target.value })}
      />
    </label>
  );
  return (
    <div className="row pricing-fields">
      <label>
        Terceiro{" "}
        <select ref={partner} value={filter.partner} onChange={(e) => set({ ...filter, partner: e.target.value })}>
          <option value="">Todos</option>
          {names.map((name) => (
            <option key={name}>{name}</option>
          ))}
        </select>
      </label>
      <label>
        Período de{" "}
        <select
          value={filter.by}
          onChange={(e) => set({ ...filter, by: e.target.value === "release" ? "release" : "dispatch" })}
        >
          <option value="release">Liberação para pagamento</option>
          <option value="dispatch">Envio ao terceiro</option>
        </select>
      </label>
      {date("De", "from")}
      {date("Até", "until")}
    </div>
  );
}
