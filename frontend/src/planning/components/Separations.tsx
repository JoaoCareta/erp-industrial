import React from "react";
import { kits } from "../../shared/format/quantity";
import { useApi, usePermission } from "../../shared/session/PlantSession";
import { EntryForm } from "../../shared/ui/EntryForm";
import { cancelSeparation, separate } from "../api";
import { separationState, type AssemblyOrder } from "../domain/assembly";

type Props = {
  order: AssemblyOrder;
  /** Kits simulados que cabem na capacidade; zero quando não há separação possível. */
  simulated: number;
  separated: () => void;
  cancelled: () => void;
  done: () => void;
};

/** Confirmação da separação simulada e cancelamento do saldo ainda não conferido. */
export function Separations({ order, simulated, separated, cancelled, done }: Readonly<Props>) {
  const api = useApi();
  const canWrite = usePermission("planning.write");
  const orderId = order.orderId;
  return (
    <>
      {canWrite && simulated > 0 && simulated <= order.remaining && (
        <EntryForm
          key={orderId + simulated}
          command={"planning.separate:" + orderId + ":" + simulated}
          label="Confirmar separação"
          fields={[]}
          submit={async (key) => {
            await separate(api, orderId, key, simulated);
            separated();
          }}
          done={done}
        />
      )}
      {order.separations.length > 0 && (
        <ul>
          {order.separations.map((s) => (
            <li key={s.id}>
              Separação de {kits(s.quantity)} · Conferidos {s.consumed} · {separationState(s)}
              {canWrite && !s.cancelled && s.quantity > s.consumed && (
                <EntryForm
                  command={"planning.cancel:" + s.id}
                  label="Cancelar separação"
                  fields={[]}
                  submit={async () => {
                    await cancelSeparation(api, orderId, s.id);
                    cancelled();
                  }}
                  done={done}
                />
              )}
            </li>
          ))}
        </ul>
      )}
    </>
  );
}
