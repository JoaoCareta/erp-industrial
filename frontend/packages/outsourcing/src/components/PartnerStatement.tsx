import React, { useRef } from "react";
import { orderNumber } from "@erp/production";
import { byDate, useDebounced, usePagedRead } from "@erp/shared/reads/usePagedRead";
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
  shownLots,
  shownPartners,
  type PartnerTotals,
  type Statement,
  type StatementFilter,
} from "../domain/statement";
import { goTo } from "@erp/shared/ui/goTo";
import { Loading } from "@erp/shared/ui/Loading";
import { StatementFilters } from "./StatementFilters";
import { StatementTable } from "./StatementTable";

/** Uma linha por terceiro; o nome abre os lotes dele. */
function AllPartners({ statement, choose }: Readonly<{ statement: Statement; choose: (partner: string) => void }>) {
  const shown = shownPartners(statement.total);
  return (
    <StatementTable
      label="Resumo por terceiro"
      columns={partnerColumns(statement.total.payable !== null, shown)}
      rows={statement.partners.map(({ partner, totals }) => ({
        id: partner,
        cells: [
          <button type="button" key={partner} onClick={() => choose(partner)}>
            {partner}
          </button>,
          ...partnerCells(totals, shown),
        ],
      }))}
      total={["Total", ...partnerCells(statement.total, shown)]}
    />
  );
}

type LotsProps = {
  filter: StatementFilter;
  totals: PartnerTotals;
  revision: number;
  open: (id: string) => void;
  /** Outra página: a tabela volta ao começo. */
  turned: () => void;
};

/** Os lotes do terceiro no período, com o total de todos eles no pé, mesmo os das outras páginas. */
function PartnerLots({ filter, totals, revision, open, turned }: Readonly<LotsProps>) {
  const lots = usePagedRead<Shipment>(useApi(), outsourcingPaths.partnerLots(filter), revision, { ...byDate, turned });
  if (lots.items === "error")
    return <ReadError message={"Não foi possível carregar os lotes de " + filter.partner + "."} retry={lots.reload} />;
  if (!lots.items) return <Loading>Consultando lotes…</Loading>;
  const shown = shownLots(totals);
  return (
    <>
      <StatementTable
        label={"Lotes de " + filter.partner}
        columns={lotColumns(totals.payable !== null, shown)}
        rows={lots.items.map((lot) => ({
          id: lot.id,
          cells: [
            <button type="button" key={lot.id} onClick={() => open(lot.id)}>
              Lote {lot.lotNumber} · {orderNumber(lot.number)}
            </button>,
            ...lotCells(lot, shown),
          ],
        }))}
        total={["Total de " + filter.partner, ...lotTotalCells(totals, shown)]}
      />
      {lots.nav}
    </>
  );
}

type ResultProps = Omit<LotsProps, "totals" | "turned"> & {
  choose: (partner: string) => void;
};

/** O período recusado mostra só o motivo, e os filtros continuam na tela. */
function Result({ filter, revision, open, choose }: Readonly<ResultProps>) {
  const title = useRef<HTMLHeadingElement>(null);
  const { value, refusal, reload } = useRead<Statement>(useApi(), outsourcingPaths.statement(filter), revision);
  if (value === "error")
    return <ReadError message="Não foi possível carregar o resumo por terceiro." refusal={refusal} retry={reload} />;
  if (!value) return <Loading>Consultando resumo…</Loading>;
  const empty = <p>{emptyText(filter.by)}</p>;
  if (filter.partner === "")
    return value.partners.length > 0 ? <AllPartners statement={value} choose={choose} /> : empty;
  const totals = value.partners.find((p) => samePartner(p.partner, filter.partner))?.totals;
  const left = totals && openText(totals);
  return (
    <>
      <h3 ref={title} tabIndex={-1}>
        {filter.partner}
      </h3>
      {totals && totals.lots > 0 ? (
        // Outro terceiro começa do zero: a leitura paginada manteria os lotes do anterior até a resposta chegar.
        <PartnerLots
          key={filter.partner}
          filter={filter}
          totals={totals}
          revision={revision}
          open={open}
          turned={() => goTo(title.current)}
        />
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
  /** Abre o lote na aba Lotes. */
  open: (id: string) => void;
};

/** O que foi entregue a cada terceiro e quanto pagar, por liberação ou por envio (pedido do cliente de 15/12/2026). */
export function PartnerStatement({ filter, setFilter, names, revision, open }: Readonly<Props>) {
  const select = useRef<HTMLSelectElement>(null);
  // Uma remessa com outra grafia do terceiro escolhido muda o nome dele na lista; o filtro acompanha.
  const named = (f: StatementFilter) => ({ ...f, partner: names.find((n) => samePartner(n, f.partner)) ?? f.partner });
  const settled = named(useDebounced(filter));
  return (
    <section className="lot-statement">
      <h2>Resumo por terceiro</h2>
      <StatementFilters filter={named(filter)} names={names} partner={select} set={setFilter} />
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
