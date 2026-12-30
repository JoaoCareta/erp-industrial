import React, { useEffect, useRef, useState } from "react";
import { ApiError, Status } from "@erp/shared/api/http";
import { textLimits } from "@erp/shared/domain/textLimits";
import { channelNameKey, type Channel } from "../domain/pricing";

type Props = {
  id: string;
  channels: Channel[];
  busy: boolean;
  add: (name: string) => Promise<void>;
  cancel: () => void;
};

/** O limite do nome, que o servidor também confere depois de limpar o texto (`SalesChannel`). */
const NAME_MISSING = "Informe o nome do canal.";
const NAME_TAKEN = "Já existe um canal com esse nome.";
const NAME_LONG = "Informe um nome de até " + textLimits.channelName + " caracteres.";

/**
 * O identificador nasce com o formulário: um reenvio após resposta perdida grava o mesmo canal. O campo não tem `required` nem
 * `maxlength`: o navegador só dá a bolha e corta o colado em silêncio; a tela diz o motivo e marca o campo.
 */
export function NewChannel({ id, channels, busy, add, cancel }: Readonly<Props>) {
  const [name, setName] = useState("");
  const [error, setError] = useState("");
  const input = useRef<HTMLInputElement>(null);
  useEffect(() => input.current?.focus(), []);
  const long = name.trim().length > textLimits.channelName;
  const message = error || (long ? NAME_LONG : "");
  function refuse(text: string) {
    setError(text);
    input.current?.focus();
  }
  async function submit() {
    const trimmed = name.trim();
    const taken = channels.some((c) => channelNameKey(c.name) === channelNameKey(trimmed));
    if (!trimmed) return refuse(NAME_MISSING);
    if (long) return input.current?.focus();
    if (taken) return refuse(NAME_TAKEN);
    setError("");
    try {
      await add(trimmed);
    } catch (error) {
      // O 409 é o nome que outro canal gravou depois da leitura da lista: a mesma recusa, com o campo marcado.
      const repeated = error instanceof ApiError && error.status === Status.CONFLICT;
      setError(repeated ? NAME_TAKEN : "Não foi possível adicionar o canal.");
    }
  }
  return (
    <form
      id={id}
      className="price-editor"
      aria-label="Adicionar canal"
      noValidate
      onSubmit={(e) => {
        e.preventDefault();
        void submit();
      }}
    >
      <label htmlFor={id + "-name"}>Nome do canal</label>
      <input
        ref={input}
        id={id + "-name"}
        value={name}
        disabled={busy}
        aria-invalid={error === NAME_MISSING || error === NAME_TAKEN || long}
        aria-describedby={message ? id + "-error" : undefined}
        onChange={(e) => {
          setName(e.target.value);
          setError("");
        }}
      />
      {message && (
        <p id={id + "-error"} className="field-error" role="alert">
          {message}
        </p>
      )}
      <div className="price-actions">
        <button type="submit" disabled={busy} aria-busy={busy}>
          Adicionar e habilitar
        </button>
        <button type="button" disabled={busy} onClick={cancel}>
          Cancelar
        </button>
      </div>
    </form>
  );
}
