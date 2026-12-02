import React, { useRef, useState } from "react";
import { orderNumber } from "../../production";
import { kits } from "../../shared/format/quantity";
import { routes } from "../../shared/navigation/routes";
import { useRead } from "../../shared/reads/useRead";
import { useApi, useNavigate, useAllowed } from "../../shared/session/PlantSession";
import { ReadError } from "../../shared/ui/ReadError";
import { planningPaths } from "../api";
import { limitingParts, missingText, shortages, type AssemblyOrder, type Capacity } from "../domain/assembly";
import { ComponentTable } from "./ComponentTable";
import { Separations } from "./Separations";
import "../planning.css";

type Props = { productId: string; version: string; capacity: Capacity; refresh: () => void };

function SimulationResult(props: { capacity: Capacity; simulated: number; order?: AssemblyOrder; clear: () => void }) {
  const { capacity, simulated, order, clear } = props;
  return (
    <div role="status">
      <strong>{kits(Math.max(0, capacity.kits - simulated))} após separar</strong>
      {shortages(capacity, simulated).map(({ part, missing }) => (
        <p key={part.partId}>
          {missingText(missing)} de {part.name}.
        </p>
      ))}
      {order && simulated > order.remaining && <p>A OS permite separar até {kits(order.remaining)}.</p>}
      <button onClick={clear}>Limpar simulação</button>
    </div>
  );
}

/** A simulação usa os saldos da ficha. Só a confirmação compromete peças e identifica a OS no estoque. */
export function AssemblySeparation({ productId, version, capacity, refresh }: Props) {
  const api = useApi();
  const navigate = useNavigate();
  const canOpenOrder = useAllowed("orders.open", "production.read");
  const orders = useRead<AssemblyOrder[]>(api, planningPaths.orders(productId, version));
  const [selected, select] = useState("");
  const [count, setCount] = useState("");
  const [simulated, simulate] = useState(0);
  const [notice, notify] = useState("");
  const input = useRef<HTMLInputElement>(null);
  const order = orders.value && orders.value !== "error" ? orders.value.find((o) => o.orderId === selected) : undefined;
  const clear = (message?: string) => {
    simulate(0);
    setCount("");
    if (message) notify(message);
    input.current?.focus();
  };
  return (
    <section className="assembly-detail" aria-label="Detalhe de montagem">
      <h2>Capacidade de montagem: {kits(capacity.kits)}</h2>
      <p>Componente limitante · {limitingParts(capacity).join(", ")}</p>
      <div className="assembly-work">
        <div>
          {orders.value === "error" ? (
            <ReadError retry={orders.reload} />
          ) : (
            orders.value && (
              <label>
                OS da montagem{" "}
                <select
                  value={selected}
                  onChange={(e) => {
                    select(e.target.value);
                    simulate(0);
                    setCount("");
                    notify("");
                  }}
                >
                  <option value="">Selecione</option>
                  {orders.value.map((o) => (
                    <option key={o.orderId} value={o.orderId}>
                      {orderNumber(o.orderNumber)} · {kits(o.remaining)} a separar
                    </option>
                  ))}
                </select>
              </label>
            )
          )}
          <form
            className="assembly-simulation"
            onSubmit={(e) => {
              e.preventDefault();
              simulate(Number(count));
            }}
          >
            <label>
              Kits para simular
              <input
                ref={input}
                type="number"
                min="1"
                max="2147483647"
                step="1"
                required
                disabled={!order}
                value={count}
                onChange={(e) => {
                  setCount(e.target.value);
                  simulate(0);
                }}
              />
            </label>
            <button type="submit" disabled={!order}>
              Simular separação
            </button>
            {!order && <small>Selecione uma OS para simular a separação.</small>}
          </form>
          {simulated > 0 && (
            <SimulationResult capacity={capacity} simulated={simulated} order={order} clear={() => clear()} />
          )}
          {order && canOpenOrder && (
            <button onClick={() => navigate(routes.order(selected))}>Abrir conferências da OS</button>
          )}
        </div>
        <ComponentTable capacity={capacity} simulated={simulated} />
      </div>
      {order && (
        <Separations
          order={order}
          simulated={simulated <= capacity.kits ? simulated : 0}
          separated={() => clear("Separação confirmada para " + orderNumber(order.orderNumber) + ".")}
          cancelled={() => {
            notify("Saldo da separação liberado para montagem.");
            input.current?.focus();
          }}
          done={() => {
            refresh();
            orders.refresh();
          }}
        />
      )}
      {notice && <p role="status">{notice}</p>}
    </section>
  );
}
