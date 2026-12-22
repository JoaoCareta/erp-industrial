import React from "react";
import { counted } from "@erp/shared/domain/plural";
import { kits } from "@erp/shared/format/quantity";
import { routes } from "@erp/shared/navigation/routes";
import { useNavigate } from "@erp/shared/session/PlantSession";
import { LiveValue } from "@erp/shared/ui/LiveValue";
import { DataTable } from "@erp/shared/ui/DataTable";
import { capacityGroups, limitingText, type AssemblyCapacity } from "../domain/capacity";

function CapacityTable({ rows }: Readonly<{ rows: AssemblyCapacity[] }>) {
  const navigate = useNavigate();
  return (
    <DataTable
      columns={["Produto", "Dá para montar", { label: "Componentes limitantes", text: true }]}
      rows={rows.map((row) => ({
        id: row.productId + "|" + row.version,
        cells: [
          <button key="sheet" onClick={() => navigate(routes.planningSheet(row.productId, row.version))}>
            {row.productName} · V{row.version}
          </button>,
          <LiveValue key="kits">{kits(row.kits)}</LiveValue>,
          limitingText(row.limitingParts),
        ],
      }))}
    />
  );
}

/** Um grupo recolhido da capacidade; sem linhas, não aparece. */
function Collapsed({ title, rows }: Readonly<{ title: string; rows: AssemblyCapacity[] }>) {
  if (!rows.length) return null;
  return (
    <details>
      <summary>{title}</summary>
      <CapacityTable rows={rows} />
    </details>
  );
}

/** Capacidade de montagem: o que dá para montar com a versão em uso; o zerado e as versões antigas ficam a um clique. */
export function AssemblyList({ rows }: Readonly<{ rows: AssemblyCapacity[] }>) {
  const { ready, empty, older } = capacityGroups(rows);
  return (
    <>
      {ready.length > 0 ? <CapacityTable rows={ready} /> : <p>Nenhum produto dá para montar com o estoque livre.</p>}
      <Collapsed title={`Sem peças para montar · ${counted(empty.length, "produto", "produtos")}`} rows={empty} />
      <Collapsed title={`Versões antigas · ${counted(older.length, "ficha", "fichas")}`} rows={older} />
      <p className="shift-note">Cada produto é contado sozinho: montar um usa as peças livres dos outros.</p>
    </>
  );
}
