import React from "react";
import { orderNumber } from "@erp/production";
import { todayIn } from "@erp/shared/format/dates";
import type { Route } from "@erp/shared/navigation/routes";
import { useRead } from "@erp/shared/reads/useRead";
import { useAllowed, useApi, useNavigate, useTimeZone } from "@erp/shared/session/PlantSession";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { ReadError } from "@erp/shared/ui/ReadError";
import { dispatchLot, outsourcingPaths, readOrder } from "../api";
import { serviceOf, serviceOptions, sheetOfOrder, unregisteredPieces, type SourceOrder } from "../domain/lots";

const tabOf = (order: SourceOrder): Route => ({ page: "engineering", sheet: order.kits ? "product" : "subproduct" });

/** Aviso das peças que ficam fora da remessa por não estarem ligadas ao cadastro, com o caminho até a ficha de cada OS. */
function Unregistered({ orders }: Readonly<{ orders: SourceOrder[] }>) {
  const navigate = useNavigate();
  const canOpen = useAllowed("engineering.unit", "engineering.read");
  const api = useApi();
  const pending = orders.filter((o) => o.pieces.some((p) => !p.registered));
  if (pending.length === 0) return null;
  // Quem não pode ler a OS inteira cai na aba certa da Engenharia, sem a ficha aberta.
  const link = (order: SourceOrder) =>
    void readOrder(api, order.id).then(
      (whole) => navigate(whole.partial ? tabOf(order) : sheetOfOrder(whole)),
      () => navigate(tabOf(order)),
    );
  return (
    <p className="lot-warning">
      Peças da OS sem vínculo com o cadastro não vão a terceiros:{" "}
      {pending.map((order) => (
        <React.Fragment key={order.id}>
          {unregisteredPieces([order], orderNumber).join(", ")}.{" "}
          {canOpen && (
            <button
              type="button"
              className="text-action"
              aria-label={"Vincular na ficha: " + orderNumber(order.number)}
              onClick={() => link(order)}
            >
              Vincular na ficha
            </button>
          )}{" "}
        </React.Fragment>
      ))}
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
