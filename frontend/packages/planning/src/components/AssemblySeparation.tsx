import React, { useId, useRef, useState } from "react";
import { orderNumber } from "@erp/production";
import { KITS_MAX, KITS_RANGE, kits } from "@erp/shared/format/quantity";
import { routes } from "@erp/shared/navigation/routes";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useNavigate, useAllowed } from "@erp/shared/session/PlantSession";
import { quiet } from "@erp/shared/ui/forms";
import { ReadError } from "@erp/shared/ui/ReadError";
import { planningPaths } from "../api";
import {
  capacityAfter,
  limitingParts,
  missingText,
  shortages,
  type AssemblyOrder,
  type Capacity,
} from "../domain/assembly";
import { ComponentTable } from "./ComponentTable";
import { Separations } from "./Separations";
import "../planning.css";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { negativePartsWarning } from "@erp/shared/domain/partBalance";

type Props = { productId: string; version: string; capacity: Capacity; refresh: () => void };

function SimulationResult(
  props: Readonly<{ capacity: Capacity; simulated: number; order?: AssemblyOrder; clear: () => void }>,
) {
  const { capacity, simulated, order, clear } = props;
  return (
    <output>
      <strong>Capacidade depois de separar: {kits(capacityAfter(capacity, simulated, order?.held))}</strong>
      {shortages(capacity, simulated, order?.held).map(({ part, missing }) => (
        <p key={part.partId}>
          {missingText(missing, capacity.bundle)} de {part.name}.
        </p>
      ))}
      {order && simulated > order.remaining && <p>A OS permite separar até {kits(order.remaining)}.</p>}
      <button onClick={clear}>Limpar simulação</button>
    </output>
  );
}

type FormProps = {
  order?: AssemblyOrder;
  count: string;
  input: React.RefObject<HTMLInputElement | null>;
  change: (count: string) => void;
  simulate: () => void;
};

/** Fora de 1 até o teto de unidades de um lançamento, o campo diz a faixa (A2-32: o zero também; R2-01: o fracionado também). */
const outOfRange = (count: string) =>
  count !== "" && (Number(count) < 1 || Number(count) > KITS_MAX || !Number.isInteger(Number(count)));

/** Unidades para simular: inteiro de 1 até o teto de unidades de um lançamento, com uma OS escolhida. */
function SimulationForm({ order, count, input, change, simulate }: Readonly<FormProps>) {
  // Sem número, o envio diz a faixa no lugar da bolha do navegador.
  const [missing, setMissing] = useState(false);
  const id = useId();
  const refused = outOfRange(count) || (missing && count === "");
  return (
    <form
      className="assembly-simulation"
      data-calculates
      onSubmit={(e) => {
        e.preventDefault();
        setMissing(false);
        simulate();
      }}
    >
      <label>
        Unidades para simular{" "}
        <input
          ref={input}
          type="number"
          min="1"
          max={KITS_MAX}
          step="1"
          required
          disabled={!order}
          value={count}
          aria-invalid={refused || undefined}
          aria-describedby={refused ? id : undefined}
          onInvalid={(e) => {
            quiet(true)(e);
            setMissing(count === "");
          }}
          onChange={(e) => change(e.target.value)}
        />
      </label>
      {refused && (
        <p id={id} role="alert" className="field-error">
          {KITS_RANGE}
        </p>
      )}
      <button type="submit" value="save" disabled={!order}>
        Simular separação
      </button>
      {!order && <small>Selecione uma OS para simular a separação.</small>}
    </form>
  );
}

/** A OS escolhida, com as OS já lidas. */
const chosen = (orders: AssemblyOrder[] | "error" | null, id: string) =>
  orders && orders !== "error" ? orders.find((o) => o.orderId === id) : undefined;

/** A simulação usa os saldos da ficha. Só a confirmação compromete peças e identifica a OS no estoque. */
export function AssemblySeparation({ productId, version, capacity, refresh }: Readonly<Props>) {
  const api = useApi();
  const navigate = useNavigate();
  const canOpenOrder = useAllowed("orders.open", "production.read");
  const orders = useRead<AssemblyOrder[]>(api, planningPaths.orders(productId, version));
  const [selected, setSelected] = useState("");
  const [count, setCount] = useState("");
  const [simulated, setSimulated] = useState(0);
  const [notice, setNotice] = useState("");
  const input = useRef<HTMLInputElement>(null);
  const order = chosen(orders.value, selected);
  const warning = negativePartsWarning(capacity.parts.map((p) => ({ name: p.name, physical: p.ready, free: p.free })));
  // Com falta, a separação não acontece e não tira nenhuma peça (terceiro dia, T2-03): a tabela e a confirmação usam zero.
  const separable = shortages(capacity, simulated, order?.held).length === 0 ? simulated : 0;
  const clear = (message?: string) => {
    setSimulated(0);
    setCount("");
    if (message) setNotice(message);
    input.current?.focus();
  };
  return (
    <section className="assembly-detail" aria-label="Detalhe de montagem">
      <h3>Capacidade de montagem: {kits(capacity.kits)}</h3>
      <p>Componente limitante · {limitingParts(capacity).join(", ")}</p>
      {warning && (
        <p className="field-refusal" role="alert">
          {warning}
        </p>
      )}
      <div className="assembly-work">
        <div>
          {orders.value === "error" ? (
            <ReadError retry={orders.reload} message="Não foi possível carregar as OS desta ficha." />
          ) : (
            orders.value && (
              <label>
                OS da montagem{" "}
                <select
                  value={selected}
                  onChange={(e) => {
                    setSelected(e.target.value);
                    setSimulated(0);
                    setCount("");
                    setNotice("");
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
          <SimulationForm
            order={order}
            count={count}
            input={input}
            change={(next) => {
              setCount(next);
              setSimulated(0);
            }}
            simulate={() => setSimulated(Number(count))}
          />
          {simulated > 0 && (
            <SimulationResult capacity={capacity} simulated={simulated} order={order} clear={() => clear()} />
          )}
          {order && canOpenOrder && (
            <button onClick={() => navigate(routes.order(selected))}>Abrir conferências da OS</button>
          )}
        </div>
        <ComponentTable capacity={capacity} simulated={separable} held={order?.held} />
      </div>
      {order && (
        <Separations
          order={order}
          bundle={capacity.bundle}
          simulated={separable}
          separated={() => clear("Separação confirmada para " + orderNumber(order.orderNumber) + ".")}
          cancelled={() => {
            setNotice("Saldo da separação liberado para montagem.");
            input.current?.focus();
          }}
          done={() => {
            refresh();
            orders.refresh();
          }}
        />
      )}
      {notice && <StatusLine>{notice}</StatusLine>}
    </section>
  );
}
