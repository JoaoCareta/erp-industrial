import React, { useRef } from "react";
import { orderNumber } from "@erp/production";
import { useDebounced, usePagedRead } from "@erp/shared/reads/usePagedRead";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { outsourcingPaths } from "../api";
import type { Shipment } from "../domain/lots";
import {
  emptyText,
  lotCells,
  lotColumns,
  lotTotalCells,
  openText,
  partnerCells,
  partnerColumns,
  samePartner,
  type PartnerTotals,
  type Statement,
  type StatementFilter,
} from "../domain/statement";
import { StatementTable } from "./StatementTable";

type FilterProps = {
  filter: StatementFilter;
  names: string[];
  partner: React.RefObject<HTMLSelectElement | null>;
  set: (filter: StatementFilter) => void;
};

function Filters({ filter, names, partner, set }: Readonly<FilterProps>) {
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
    <div className="shift-dates">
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

/** Uma linha por terceiro; o nome abre os lotes dele. */
function AllPartners({ statement, choose }: Readonly<{ statement: Statement; choose: (partner: string) => void }>) {
  return (
    <StatementTable
      label="Resumo por terceiro"
      columns={partnerColumns(statement.total.payable !== null)}
      rows={statement.partners.map(({ partner, totals }) => ({
        id: partner,
        cells: [
          <button type="button" key={partner} onClick={() => choose(partner)}>
            {partner}
          </button>,
          ...partnerCells(totals),
        ],
      }))}
      total={["Total", ...partnerCells(statement.total)]}
    />
  );
}

type LotsProps = { filter: StatementFilter; totals: PartnerTotals; revision: number; open: (id: string) => void };

/** Os lotes do terceiro no período, com o total de todos eles no pé, mesmo os das outras páginas. */
function PartnerLots({ filter, totals, revision, open }: Readonly<LotsProps>) {
  const lots = usePagedRead<Shipment>(useApi(), outsourcingPaths.partnerLots(filter), revision);
  if (lots.items === "error") return <ReadError retry={lots.reload} />;
  if (!lots.items) return <p>Consultando lotes…</p>;
  return (
    <>
      <StatementTable
        label={"Lotes de " + filter.partner}
        columns={lotColumns(totals.payable !== null)}
        rows={lots.items.map((lot) => ({
          id: lot.id,
          cells: [
            <button type="button" key={lot.id} onClick={() => open(lot.id)}>
              Lote {lot.lotNumber} · {orderNumber(lot.number)}
            </button>,
            ...lotCells(lot),
          ],
        }))}
        total={["Total de " + filter.partner, ...lotTotalCells(totals)]}
      />
      {lots.nav}
    </>
  );
}

type ResultProps = Omit<LotsProps, "totals"> & { choose: (partner: string) => void };

/** O período recusado mostra só o motivo, e os filtros continuam na tela. */
function Result({ filter, revision, open, choose }: Readonly<ResultProps>) {
  const { value, refusal, reload } = useRead<Statement>(useApi(), outsourcingPaths.statement(filter), revision);
  if (refusal !== null) return <p role="alert">{refusal}</p>;
  if (value === "error") return <ReadError retry={reload} />;
  if (!value) return <p>Consultando resumo…</p>;
  const empty = <p>{emptyText(filter.by)}</p>;
  if (filter.partner === "")
    return value.partners.length > 0 ? <AllPartners statement={value} choose={choose} /> : empty;
  const totals = value.partners.find((p) => samePartner(p.partner, filter.partner))?.totals;
  const left = totals && openText(totals);
  return (
    <>
      <h3>{filter.partner}</h3>
      {totals && totals.lots > 0 ? (
        // Outro terceiro começa do zero: a leitura paginada manteria os lotes do anterior até a resposta chegar.
        <PartnerLots key={filter.partner} filter={filter} totals={totals} revision={revision} open={open} />
      ) : (
        empty
      )}
      {left && <p>{left}</p>}
    </>
  );
}

type Props = {
  /** Os filtros moram na página: uma falha que tira a tela do ar não os perde. */
  filter: StatementFilter;
  setFilter: (filter: StatementFilter) => void;
  /** Os terceiros já usados nas remessas. */
  names: string[];
  /** Cresce a cada registro da tela: o resumo é relido sem sair dela. */
  revision: number;
  /** Abre o lote no Detalhe do lote. */
  open: (id: string) => void;
};

/** O que foi entregue a cada terceiro e quanto pagar, por liberação ou por envio (pedido do cliente de 15/12/2026). */
export function PartnerStatement({ filter, setFilter, names, revision, open }: Readonly<Props>) {
  const select = useRef<HTMLSelectElement>(null);
  // Uma remessa com outra grafia do terceiro escolhido muda o nome dele na lista; o filtro acompanha.
  const named = (f: StatementFilter) => ({ ...f, partner: names.find((n) => samePartner(n, f.partner)) ?? f.partner });
  const settled = named(useDebounced(filter));
  return (
    <section className="lot-section lot-statement">
      <h2>Resumo por terceiro</h2>
      <Filters filter={named(filter)} names={names} partner={select} set={setFilter} />
      <Result
        filter={settled}
        revision={revision}
        open={open}
        choose={(partner) => {
          setFilter({ ...filter, partner });
          // O nome clicado sai da tela com a tabela: o foco vai ao filtro que agora o mostra.
          select.current?.focus();
        }}
      />
    </section>
  );
}
