import React, { useRef, useState } from "react";
import { pluralOf } from "@erp/shared/domain/plural";
import { kits } from "@erp/shared/format/quantity";
import { useApi, usePermission } from "@erp/shared/session/PlantSession";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { cancelSeparation, separate } from "../api";
import { separationChecks, separationState, type AssemblyOrder, type Separation } from "../domain/assembly";

type Props = {
  order: AssemblyOrder;
  /** OS de kit de produtos (ADR 0028): a separação segura produtos acabados, contados em unidades. */
  bundle?: boolean;
  /** Kits simulados que cabem na capacidade; zero quando não há separação possível. */
  simulated: number;
  separated: () => void;
  cancelled: () => void;
  done: () => void;
};

type CancelProps = {
  orderId: string;
  separation: Separation;
  bundle?: boolean;
  cancelled: () => void;
  done: () => void;
};

/** O que volta quando a separação é cancelada: as peças ao saldo livre ou, no kit de produtos, os produtos ao disponível. */
function releasedText(left: number, bundle = false) {
  return (
    (bundle ? "Os produtos de " : "As peças de ") +
    kits(left) +
    pluralOf(left, " ainda não conferida", " ainda não conferidas") +
    (bundle ? " voltam ao disponível de acabados." : " voltam ao saldo livre.")
  );
}

/**
 * "Cancelar separação" pede confirmação antes de liberar o saldo (A2-32): "Liberar saldo" envia, "Manter separação" não. O envio
 * confirmado volta ao formulário, que segue o caminho de sempre (como a venda grátis).
 */
function CancelSeparation({ orderId, separation: s, bundle, cancelled, done }: Readonly<CancelProps>) {
  const api = useApi();
  const [form, setForm] = useState<HTMLFormElement | null>(null);
  const confirmed = useRef(false);
  const left = s.quantity - s.consumed;
  return (
    <>
      <div
        className="separation-cancel"
        onSubmitCapture={(e) => {
          if (confirmed.current) {
            confirmed.current = false;
            return;
          }
          e.preventDefault();
          e.stopPropagation();
          setForm(e.target as HTMLFormElement);
        }}
      >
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
      </div>
      {form && (
        <ConfirmDialog
          danger
          title="Cancelar separação?"
          confirm="Liberar saldo"
          cancel="Manter separação"
          onConfirm={() => {
            confirmed.current = true;
            form.requestSubmit();
          }}
          close={() => setForm(null)}
        >
          {releasedText(left, bundle)}
        </ConfirmDialog>
      )}
    </>
  );
}

/** As separações que entraram desde a última leitura da mesma OS: os produtos delas se juntam no kit. */
function useJoined({ orderId, separations }: AssemblyOrder): readonly string[] {
  const ids = separations.map((s) => s.id);
  const [seen, setSeen] = useState({ orderId, ids, joined: [] as string[] });
  if (seen.orderId !== orderId || seen.ids.join() !== ids.join())
    setSeen({ orderId, ids, joined: seen.orderId === orderId ? ids.filter((id) => !seen.ids.includes(id)) : [] });
  return seen.joined;
}

/** Quatro produtos encaixados num kit; é só desenho, e o texto da separação já diz tudo. */
const KitMark = ({ joining }: Readonly<{ joining: boolean }>) => (
  <span className="kit-mark" aria-hidden="true" data-joining={joining || undefined}>
    <i />
    <i />
    <i />
    <i />
  </span>
);

/** Confirmação da separação simulada e cancelamento do saldo ainda não conferido. */
export function Separations({ order, bundle, simulated, separated, cancelled, done }: Readonly<Props>) {
  const api = useApi();
  const canWrite = usePermission("planning.write");
  const orderId = order.orderId;
  const joined = useJoined(order);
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
        <ul className="separations">
          {order.separations.map((s) => (
            <li key={s.id}>
              <span className={bundle ? "kit-separation" : undefined}>
                {bundle && <KitMark joining={joined.includes(s.id)} />}
                <span>
                  Separação de {kits(s.quantity)} · {separationChecks(s)} · {separationState(s)}
                </span>
              </span>
              {canWrite && !s.cancelled && s.quantity > s.consumed && (
                <CancelSeparation orderId={orderId} separation={s} bundle={bundle} cancelled={cancelled} done={done} />
              )}
            </li>
          ))}
        </ul>
      )}
    </>
  );
}
