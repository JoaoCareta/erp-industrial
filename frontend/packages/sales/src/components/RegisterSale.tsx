import React, { useRef, useState } from "react";
import type { PreparedSale } from "@erp/costs";
import { parseDecimal, parsePositiveDecimal } from "@erp/shared/domain/decimal";
import { todayIn } from "@erp/shared/format/dates";
import { money, moneyText } from "@erp/shared/format/money";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useTimeZone } from "@erp/shared/session/PlantSession";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { formText } from "@erp/shared/ui/forms";
import { ReadError } from "@erp/shared/ui/ReadError";
import { registerSale, salesPaths, type ProductChannelTerms, type SalesChannel } from "../api";
import { atMost, available } from "../domain/refusals";
import { feeSummary, termsOf } from "../domain/terms";

type Option = { value: string; label: string };
type Values = Record<string, string>;
export type DraftProps = { initialDraft?: PreparedSale; onDraftConsumed?: () => void };
/**
 * [availability]: o disponível de acabados de cada produto, que limita a venda antes de enviar, e os kits em disputa por
 * recontagem, que a recusa cita.
 */
type Props = DraftProps & {
  products: Option[];
  availability: Map<string, { available: number; disputed: number }>;
  refresh: () => void;
};

/** O rascunho só preenche a venda quando produto e canal ainda estão disponíveis. */
function usableDraft(draft: PreparedSale | undefined, products: Option[], channels: SalesChannel[]) {
  return draft && products.some((p) => p.value === draft.productId) && channels.some((c) => c.id === draft.channelId)
    ? draft
    : undefined;
}

/** A referência negociada só vale para o mesmo produto e canal do rascunho. */
function referenceFor(draft: PreparedSale | undefined, values: Values) {
  if (!draft) return null;
  const same =
    (values.productId ?? draft.productId) === draft.productId &&
    (values.channel ?? draft.channelId) === draft.channelId;
  return same ? draft.referencePrice : null;
}

/** A venda de R$ 0,00 (preço zero; a quantidade começa em 1). No reenvio os campos ficam travados e não contam. */
function freeSale(form: HTMLFormElement) {
  const typed = formText(new FormData(form), "unitPrice");
  return parseDecimal(typed) !== null && parsePositiveDecimal(typed) === null;
}

/**
 * Decisão do dono (R3CN02): a venda grátis é aceita, mas só depois de confirmada numa janela; "Voltar" não envia e
 * mantém o formulário. O envio confirmado volta ao formulário, que segue o caminho de sempre.
 */
function useFreeSaleConfirmation() {
  const [form, setForm] = useState<HTMLFormElement | null>(null);
  const confirmed = useRef(false);
  const intercept = (e: React.FormEvent) => {
    const target = e.target as HTMLFormElement;
    if (confirmed.current || !freeSale(target)) {
      confirmed.current = false;
      return;
    }
    e.preventDefault();
    e.stopPropagation();
    setForm(target);
  };
  const dialog = form && (
    <ConfirmDialog
      title="Registrar venda grátis?"
      confirm="Registrar venda grátis"
      cancel="Voltar"
      onConfirm={() => {
        confirmed.current = true;
        form.requestSubmit();
      }}
      close={() => setForm(null)}
    >
      O total desta venda é R$ 0,00.
    </ConfirmDialog>
  );
  return { intercept, dialog };
}

const draftKeyOf = (draft?: PreparedSale) =>
  draft && JSON.stringify([draft.productId, draft.channelId, draft.unitPrice, draft.referencePrice]);

/**
 * Congela o canal e o preço de referência quando o operador confirma. Os reenvios repetem essa carga
 * mesmo depois de o canal ser alterado ou desabilitado.
 */
export function RegisterSale({ products, availability, initialDraft, onDraftConsumed, refresh }: Props) {
  const api = useApi();
  const timeZone = useTimeZone();
  const free = useFreeSaleConfirmation();
  const channels = useRead<SalesChannel[]>(api, salesPaths.channels);
  // Sem as condições (falha de leitura) a venda segue como antes: preço digitado e sem resumo de taxas.
  const read = useRead<ProductChannelTerms[]>(api, salesPaths.terms);
  const terms = Array.isArray(read.value) ? read.value : [];
  if (channels.value === "error")
    return <ReadError message="Não foi possível carregar os canais de venda." retry={channels.reload} />;
  if (!channels.value) return <p>Consultando canais de venda…</p>;
  const active = channels.value;
  const draft = usableDraft(initialDraft, products, active);
  return (
    <>
      {!active.length && <p>Habilite um canal de venda em Custos e preços para registrar novas vendas.</p>}
      <div onSubmitCapture={free.intercept}>
        <EntryForm
          command="sales.sale"
          label="Registrar venda"
          fields={[
            { name: "productId", label: "Produto", options: products, defaultValue: draft?.productId },
            { name: "date", label: "Data", kind: "date", defaultValue: todayIn(timeZone) },
            {
              name: "channel",
              label: "Canal",
              options: active.map((c) => ({ value: c.id, label: c.name })),
              defaultValue: draft?.channelId,
            },
            { name: "quantity", label: "Quantidade", kind: "integer", min: "1" },
            {
              name: "unitPrice",
              label: "Preço unitário (R$)",
              kind: "money",
              defaultValue: draft?.unitPrice,
              clearWhen: ["productId", "channel"],
              fill: (values) => moneyText(termsOf(terms, values.productId, values.channel)?.price ?? ""),
            },
          ]}
          capture={(values) => {
            const channel = active.find((c) => c.id === values.channel);
            if (!channel) return null;
            // O servidor grava a referência do canal; a tela só a mostra.
            return { ...values, channel: channel.name, channelId: channel.id };
          }}
          preview={(values) => {
            const reference = referenceFor(draft, values);
            const fees = feeSummary(
              termsOf(terms, values.productId, values.channel),
              parseDecimal(values.unitPrice ?? ""),
            );
            return [reference == null ? null : "Preço de referência por unidade " + money(reference), fees]
              .filter(Boolean)
              .join(" · ");
          }}
          check={(values) => {
            const stock = availability.get(values.productId);
            return atMost("quantity", stock?.available ?? 0, (n) => available(n, stock?.disputed))(values);
          }}
          submit={(id, v) => registerSale(api, id, v)}
          draftKey={draftKeyOf(initialDraft)}
          onDraftConfirmed={onDraftConsumed}
          done={refresh}
        />
      </div>
      {free.dialog}
    </>
  );
}
