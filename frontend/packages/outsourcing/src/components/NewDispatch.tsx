import React from "react";
import { orderNumber } from "@erp/production";
import { useApi } from "@erp/shared/session/PlantSession";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { dispatchLot } from "../api";
import { serviceOf, serviceOptions, unregisteredPieces, type SourceOrder } from "../domain/lots";

/** Aviso das peças que ficam fora da remessa por não estarem ligadas ao cadastro. */
function Unregistered({ orders }: Readonly<{ orders: SourceOrder[] }>) {
  const pieces = unregisteredPieces(orders, orderNumber);
  if (pieces.length === 0) return null;
  return <p>Peças da OS sem vínculo com o cadastro não vão a terceiros: {pieces.join(", ")}.</p>;
}

type Props = {
  /** Nulo enquanto a lista de OS carrega. */
  orders: SourceOrder[] | null;
  /** Os terceiros já usados, sugeridos para não criar outra grafia do mesmo nome. */
  partners: string[];
  /** A remessa gravada, antes de reler a tela. */
  sent: (id: string) => void;
  done: () => void;
};

export function NewDispatch({ orders, partners, sent, done }: Readonly<Props>) {
  const api = useApi();
  const sources = orders ?? [];
  return (
    <details>
      <summary>Nova remessa</summary>
      <Unregistered orders={sources} />
      <EntryForm
        command="outsourcing.dispatch"
        label="Registrar remessa"
        fields={[
          { name: "piece", label: "OS e serviço", options: serviceOptions(sources, orderNumber) },
          { name: "partner", label: "Terceiro", maxLength: 160, suggestions: partners },
          { name: "date", label: "Data de envio", kind: "date" },
          { name: "quantity", label: "Quantidade enviada", kind: "integer", min: "1" },
          { name: "unitPrice", label: "Valor unitário do serviço", kind: "money" },
        ]}
        confirmation="Remessa registrada."
        submit={async (id, { piece, ...v }) => {
          await dispatchLot(api, id, { ...v, ...serviceOf(String(piece)) });
          sent(id);
        }}
        done={done}
      />
    </details>
  );
}
