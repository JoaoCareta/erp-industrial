import React from "react";
import { formatDate } from "@erp/shared/format/dates";
import { money } from "@erp/shared/format/money";
import { displayQuantity } from "@erp/shared/format/quantity";
import { useApi, useAllowed } from "@erp/shared/session/PlantSession";
import { EntryArea } from "@erp/shared/ui/EntryArea";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { reversePurchase, type Purchase, type PurchaseMaterial } from "../api";

function Row({
  purchase: p,
  material,
  done,
}: Readonly<{ purchase: Purchase; material?: PurchaseMaterial; done: () => void }>) {
  const api = useApi();
  const canWrite = useAllowed("purchases.write.unit", "purchases.write");
  return (
    <li>
      {formatDate(p.date)} · {p.supplier} · {material?.name} · {displayQuantity(p.quantity, material?.unitCode ?? "")}
      {p.amount != null && <> · {money(p.amount)}</>}
      {p.unitPrice != null && (
        <>
          {" "}
          · {money(p.unitPrice)} por {material?.unitCode}
        </>
      )}
      {p.reversed && " · Estornada"}
      {/* Estornada, a compra perde o formulário, e a confirmação do estorno fica no lugar dele. */}
      {canWrite && (
        <EntryArea open={!p.reversed}>
          <details>
            <summary>Estornar compra</summary>
            <EntryForm
              label="Confirmar estorno"
              command={"purchases.reverse:" + p.id}
              fields={[]}
              submit={() => reversePurchase(api, p.id)}
              done={done}
            />
          </details>
        </EntryArea>
      )}
    </li>
  );
}

type HistoryProps = {
  purchases: Purchase[];
  refused: boolean;
  selected: string;
  materials: PurchaseMaterial[];
  done: () => void;
};

/** As compras da página. A compra aberta por um link que não existe avisa; o motivo do filtro recusado fica no `nav`. */
export function History({ purchases, refused, selected, materials, done }: Readonly<HistoryProps>) {
  return (
    <>
      <ul>
        {purchases.map((p) => (
          <Row key={p.id} purchase={p} material={materials.find((m) => m.id === p.materialId)} done={done} />
        ))}
      </ul>
      {selected && purchases.length === 0 && !refused && <p>Compra não encontrada.</p>}
    </>
  );
}
