import React, { useEffect, useId, useRef, useState } from "react";
import { ApiError, Status } from "@erp/shared/api/http";
import { channelNameKey, rateKeys, type Channel, type WriteChannel } from "../domain/pricing";
import { ChannelEditor } from "./ChannelEditor";

type Props = { channels: Channel[]; write: WriteChannel; busy: boolean };
type RowProps = {
  channel: Channel;
  prefix: string;
  opened: boolean;
  busy: boolean;
  write: WriteChannel;
  toggle: (button: HTMLButtonElement) => void;
  close: () => void;
  fail: (message: string) => void;
};

function ChannelRow({ channel: c, prefix, opened, busy, write, toggle, close, fail }: Readonly<RowProps>) {
  const pending = rateKeys.some((key) => c.rates[key] === null);
  const controls = opened ? prefix + c.id : undefined;
  const expand = (e: React.MouseEvent<HTMLButtonElement>) => toggle(e.currentTarget);
  return (
    <div>
      <div className="channel-row">
        <div>
          <strong>{c.name}</strong>
          <small>
            {pending ? (
              <button
                type="button"
                className="price-link"
                disabled={busy}
                aria-label={"Configurar taxas de " + c.name}
                aria-controls={controls}
                aria-expanded={opened}
                onClick={expand}
              >
                Taxas a configurar
              </button>
            ) : (
              "Taxas definidas"
            )}
          </small>
        </div>
        <button
          id={prefix + c.id + "-trigger"}
          type="button"
          disabled={busy}
          aria-controls={controls}
          aria-expanded={opened}
          onClick={expand}
          aria-label={"Taxas de " + c.name}
        >
          Taxas
        </button>
        <label className="channel-toggle">
          <input
            type="checkbox"
            checked={c.active}
            disabled={busy}
            aria-label={"Habilitar " + c.name}
            onChange={() => {
              fail("");
              write(c.id, { active: !c.active }).catch(() => fail("Não foi possível alterar o canal " + c.name + "."));
            }}
          />
          {c.active ? "Habilitado" : "Desabilitado"}
        </label>
      </div>
      {opened && <ChannelEditor id={prefix + c.id} setting="rates" channel={c} write={write} close={close} />}
    </div>
  );
}

type NewProps = {
  id: string;
  channels: Channel[];
  busy: boolean;
  add: (name: string) => Promise<void>;
  cancel: () => void;
};

const NAME_MISSING = "Informe o nome do canal.";
const NAME_TAKEN = "Já existe um canal com esse nome.";

/** O identificador nasce com o formulário: um reenvio após resposta perdida grava o mesmo canal. */
function NewChannel({ id, channels, busy, add, cancel }: Readonly<NewProps>) {
  const [name, setName] = useState("");
  const [error, setError] = useState("");
  const input = useRef<HTMLInputElement>(null);
  useEffect(() => input.current?.focus(), []);
  async function submit() {
    const trimmed = name.trim();
    const taken = channels.some((c) => channelNameKey(c.name) === channelNameKey(trimmed));
    if (!trimmed) return setError(NAME_MISSING);
    if (taken) return setError(NAME_TAKEN);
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
      onSubmit={(e) => {
        e.preventDefault();
        void submit();
      }}
    >
      <label htmlFor={id + "-name"}>Nome do canal</label>
      <input
        ref={input}
        id={id + "-name"}
        maxLength={70}
        required
        value={name}
        disabled={busy}
        aria-invalid={error === NAME_MISSING || error === NAME_TAKEN}
        onChange={(e) => {
          setName(e.target.value);
          setError("");
        }}
      />
      <div className="price-actions">
        <button type="submit" disabled={busy}>
          Adicionar e habilitar
        </button>
        <button type="button" disabled={busy} onClick={cancel}>
          Cancelar
        </button>
      </div>
      {error && <p role="alert">{error}</p>}
    </form>
  );
}

/** Canais da unidade: habilitação, taxas padrão e inclusão. O foco volta ao gatilho ao fechar um editor. */
export function ChannelSettings({ channels, write, busy }: Readonly<Props>) {
  const [edit, setEdit] = useState("");
  const [error, setError] = useState("");
  const [newId, setNewId] = useState(() => crypto.randomUUID());
  const prefix = useId();
  const opener = useRef<{ button: HTMLButtonElement | null; fallback: string } | null>(null);
  // Só um fechamento devolve o foco: um efeito atrasado da montagem não pode consumi-lo ao abrir o editor.
  const restore = useRef(false);
  function close() {
    restore.current = true;
    setEdit("");
  }
  function toggle(id: string, button: HTMLButtonElement) {
    opener.current = { button, fallback: prefix + id + "-trigger" };
    setError("");
    if (edit === id) return close();
    restore.current = false;
    setEdit(id);
  }
  useEffect(() => {
    // Um botão desabilitado não recebe foco: espera a gravação terminar.
    if (!restore.current || edit || busy || !opener.current) return;
    const { button, fallback } = opener.current;
    (button?.isConnected ? button : document.getElementById(fallback))?.focus();
    opener.current = null;
    restore.current = false;
  }, [edit, busy]);
  async function add(name: string) {
    await write(newId, { name, active: true });
    opener.current = { button: null, fallback: prefix + newId + "-trigger" };
    setNewId(crypto.randomUUID());
    close();
  }
  return (
    <>
      <h2>Canais de venda</h2>
      <p>Habilite os canais usados pela unidade e defina as taxas padrão.</p>
      <div className="channel-list">
        {channels.map((c) => (
          <ChannelRow
            key={c.id}
            channel={c}
            prefix={prefix}
            opened={edit === c.id}
            busy={busy}
            write={write}
            toggle={(button) => toggle(c.id, button)}
            close={close}
            fail={setError}
          />
        ))}
      </div>
      <button
        type="button"
        aria-expanded={edit === "new"}
        aria-controls={edit === "new" ? prefix + "-new" : undefined}
        disabled={busy}
        onClick={(e) => toggle("new", e.currentTarget)}
      >
        Adicionar canal
      </button>
      {edit === "new" && <NewChannel id={prefix + "-new"} channels={channels} busy={busy} add={add} cancel={close} />}
      {error && <p role="alert">{error}</p>}
    </>
  );
}
