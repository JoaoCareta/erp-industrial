import React, { useEffect, useId, useRef, useState } from "react";
import { ApiError, refusalDetail } from "@erp/shared/api/http";
import { centsDecimal, moneyText, moneyValue } from "@erp/shared/format/money";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import {
  isPercent,
  rateKeys,
  rateLabels,
  settingChanges,
  settingValue,
  type Channel,
  type ChannelPatch,
  type Setting,
  type SettingRefusal,
  type SingleSetting,
  type WriteChannel,
} from "../domain/pricing";
import { formText } from "@erp/shared/ui/forms";

const labels = {
  ...rateLabels,
  rates: "Taxas e imposto",
  ref: "Preço de referência",
  fixedOverride: "Taxa fixa específica",
};

const notes: Partial<Record<Setting, string>> = {
  fixedOverride: "Deixe em branco para usar a taxa fixa padrão do canal.",
  ref: "O preço de referência é por unidade.",
};
const rateNote =
  "Os percentuais incidem sobre o preço final. A taxa fixa é em reais por unidade. Em branco fica pendente. Use zero se a taxa não se aplicar.";

type EditorProps = { id?: string; channel: Channel; setting: Setting; write: WriteChannel; close: () => void };

function Field({
  channel,
  field,
  first,
  busy,
  invalid,
}: Readonly<{
  channel: Channel;
  field: SingleSetting;
  first: boolean;
  busy: boolean;
  invalid: boolean;
}>) {
  const percentage = isPercent(field);
  const value = settingValue(channel, field);
  return (
    <label>
      {labels[field]} ({percentage ? "%" : "R$"})
      <AmountInput
        autoFocus={first}
        keepSign
        name={field}
        defaultValue={value === null ? "" : moneyText(centsDecimal(value))}
        disabled={busy}
        aria-invalid={invalid}
      />
    </label>
  );
}

/** Aparece logo abaixo da linha que o abriu: editar uma taxa pendente mantém o contexto comercial à vista. */
export function ChannelEditor({ id, channel, setting, write, close }: Readonly<EditorProps>) {
  const productSetting = setting === "ref" || setting === "fixedOverride";
  const keys: readonly SingleSetting[] = setting === "rates" ? rateKeys : [setting];
  // A recusa do servidor marca o campo quando o editor tem um só; a das taxas juntas (a soma) não aponta nenhum.
  const [error, setError] = useState<SettingRefusal | null>(null);
  const [busy, setBusy] = useState(false);
  async function save(form: HTMLFormElement) {
    const values = new FormData(form);
    const fields = settingChanges(channel, keys, (key) => moneyValue(formText(values, key)));
    if ("refused" in fields) return setError(fields);
    if (Object.keys(fields).length === 0) return close();
    setBusy(true);
    setError(null);
    try {
      await write(channel.id, (productSetting ? fields : { rates: fields }) as ChannelPatch, productSetting);
      close();
    } catch (error_) {
      const fallback = "Não foi possível salvar. Confira os valores e tente novamente.";
      const text = error_ instanceof ApiError ? refusalDetail(error_, fallback) : fallback;
      setError({ refused: keys.length === 1 ? keys[0] : setting, text });
    } finally {
      setBusy(false);
    }
  }
  return (
    <form
      id={id}
      className="price-editor"
      aria-label={"Editar " + labels[setting]}
      // O `pattern` dos campos barraria o "-" com bolha; quem recusa o negativo, com a frase, é a tela.
      noValidate
      // Corrigido o valor, a recusa e a marca do campo saem; o próximo Salvar confere de novo.
      onChange={() => setError(null)}
      onSubmit={(event) => {
        event.preventDefault();
        void save(event.currentTarget);
      }}
    >
      <p>
        {productSetting
          ? "Este produto em " + channel.name
          : "Padrão de " + channel.name + " para os produtos da unidade"}
        .
      </p>
      <div className="price-fields">
        {keys.map((key, i) => (
          <Field key={key} channel={channel} field={key} first={i === 0} busy={busy} invalid={error?.refused === key} />
        ))}
      </div>
      <p className="price-note">{notes[setting] ?? rateNote}</p>
      {error && <p role="alert">{error.text}</p>}
      <div className="price-actions">
        <button type="submit" disabled={busy}>
          Salvar
        </button>
        <button type="button" disabled={busy} onClick={close}>
          Cancelar
        </button>
      </div>
    </form>
  );
}

type SlotOptions = { channel: Channel; canManage: boolean; busy: boolean; write: WriteChannel };

/** Um editor aberto por vez na negociação. Ao fechar, o foco volta ao botão que o abriu. */
export function useEditorSlots({ channel, canManage, busy, write }: SlotOptions) {
  const [editor, setEditor] = useState<Setting | null>(null);
  const editorId = useId();
  const opener = useRef<HTMLButtonElement | null>(null);
  useEffect(() => {
    if (!editor && opener.current) {
      opener.current.focus();
      opener.current = null;
    }
  }, [editor]);
  const action = (key: Setting, name: string, missing = false) => {
    if (!canManage) return missing ? <span>Pendente</span> : null;
    return (
      <button
        type="button"
        className="price-link"
        aria-label={"Editar " + name}
        disabled={busy}
        aria-expanded={editor === key}
        aria-controls={editor === key ? editorId : undefined}
        onClick={(e) => {
          opener.current = e.currentTarget;
          setEditor(editor === key ? null : key);
        }}
      >
        {missing ? "A configurar" : "Editar"}
      </button>
    );
  };
  const after = (key: Setting) =>
    editor === key && (
      <ChannelEditor
        key={key}
        id={editorId}
        setting={key}
        channel={channel}
        write={write}
        close={() => setEditor(null)}
      />
    );
  return { action, after };
}

export type EditorSlots = ReturnType<typeof useEditorSlots>;
