import React, { useEffect, useRef } from "react";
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
  type PartnerTotals,
  type Statement,
  type StatementFilter,
} from "../domain/statement";
import { goTo } from "@erp/shared/ui/goTo";
import { StatementFilters } from "./StatementFilters";
import { StatementTable } from "./StatementTable";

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

type ResultProps = Omit<LotsProps, "totals" | "turned"> & {
  choose: (partner: string) => void;
  shown: () => void;
};

/** O período recusado mostra só o motivo, e os filtros continuam na tela. */
function Result({ filter, revision, open, choose, shown }: Readonly<ResultProps>) {
  const title = useRef<HTMLHeadingElement>(null);
  const { value, refusal, reload } = useRead<Statement>(useApi(), outsourcingPaths.statement(filter), revision);
  const answered = value !== null;
  useEffect(() => {
    if (answered) shown();
  }, [answered, shown]);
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
  /** Abre o lote no Detalhe do lote. */
  open: (id: string) => void;
  /** O resumo chegou, e o que fica abaixo dele não muda mais de lugar. */
  shown: () => void;
};

/** O que foi entregue a cada terceiro e quanto pagar, por liberação ou por envio (pedido do cliente de 15/12/2026). */
export function PartnerStatement({ filter, setFilter, names, revision, open, shown }: Readonly<Props>) {
  const select = useRef<HTMLSelectElement>(null);
  // Uma remessa com outra grafia do terceiro escolhido muda o nome dele na lista; o filtro acompanha.
  const named = (f: StatementFilter) => ({ ...f, partner: names.find((n) => samePartner(n, f.partner)) ?? f.partner });
  const settled = named(useDebounced(filter));
  return (
    <section className="lot-section lot-statement">
      <h2>Resumo por terceiro</h2>
      <StatementFilters filter={named(filter)} names={names} partner={select} set={setFilter} />
      <Result
        filter={settled}
        revision={revision}
        open={open}
        shown={shown}
        choose={(partner) => {
          setFilter({ ...filter, partner });
          // O nome clicado sai da tela com a tabela: o foco vai ao filtro que agora o mostra.
          select.current?.focus();
        }}
      />
    </section>
  );
}
