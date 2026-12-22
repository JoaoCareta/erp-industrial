import React from "react";
import { orderNumber } from "@erp/production";
import { todayIn } from "@erp/shared/format/dates";
import { useRead } from "@erp/shared/reads/useRead";
import { useAllowed, useApi, useNavigate, useTimeZone } from "@erp/shared/session/PlantSession";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { ReadError } from "@erp/shared/ui/ReadError";
import { dispatchLot, outsourcingPaths } from "../api";
import { serviceOf, serviceOptions, unregisteredPieces, type SourceOrder } from "../domain/lots";

/** Aviso das peças que ficam fora da remessa por não estarem ligadas ao cadastro, com o caminho para resolver. */
function Unregistered({ orders }: Readonly<{ orders: SourceOrder[] }>) {
  const navigate = useNavigate();
  const canOpen = useAllowed("engineering.unit", "engineering.read");
  const pieces = unregisteredPieces(orders, orderNumber);
  if (pieces.length === 0) return null;
  return (
    <p className="lot-warning">
      Peças da OS sem vínculo com o cadastro não vão a terceiros: {pieces.join(", ")}.{" "}
      {canOpen && (
        <button type="button" className="text-action" onClick={() => navigate({ page: "engineering" })}>
          Vincular na ficha
        </button>
      )}
    </p>
  );
}

type Props = {
  /** Os terceiros já usados, sugeridos para não criar outra grafia do mesmo nome. */
  partners: string[];
  /** A remessa gravada, antes de reler a tela. */
  sent: (id: string) => void;
  done: () => void;
};

export function NewDispatch({ partners, sent, done }: Readonly<Props>) {
  const api = useApi();
  const today = todayIn(useTimeZone());
  const orders = useRead<SourceOrder[]>(api, outsourcingPaths.orders);
  const sources = Array.isArray(orders.value) ? orders.value : [];
  return (
    <>
      {orders.value === "error" && (
        <ReadError message="Não foi possível carregar as OS para a remessa." retry={orders.reload} />
      )}
      <Unregistered orders={sources} />
      <EntryForm
        command="outsourcing.dispatch"
        label="Registrar remessa"
        fields={[
          { name: "piece", label: "OS e serviço", options: serviceOptions(sources, orderNumber) },
          { name: "partner", label: "Terceiro", maxLength: 160, suggestions: partners },
          { name: "date", label: "Data de envio", kind: "date", defaultValue: today },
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
    </>
  );
}
