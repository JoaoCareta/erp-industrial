import React, { useEffect, useId, useRef, useState } from "react";
import { rateKeys, type Channel, type WriteChannel } from "../domain/pricing";
import { ChannelEditor } from "./ChannelEditor";
import { NewChannel } from "./NewChannel";

type Props = { channels: Channel[]; write: WriteChannel; busy: boolean };
type RowProps = {
  channel: Channel;
  prefix: string;
  opened: boolean;
  busy: boolean;
  write: WriteChannel;
  toggle: () => void;
  close: () => void;
  fail: (message: string) => void;
};

function ChannelRow({ channel: c, prefix, opened, busy, write, toggle, close, fail }: Readonly<RowProps>) {
  const pending = rateKeys.some((key) => c.rates[key] === null);
  return (
    <div>
      <div className="channel-row">
        <div>
          <strong>{c.name}</strong>
          <small data-pending={pending || undefined}>{pending ? "Taxas a configurar" : "Taxas definidas"}</small>
        </div>
        <button
          id={prefix + c.id + "-trigger"}
          type="button"
          disabled={busy}
          aria-controls={opened ? prefix + c.id : undefined}
          aria-expanded={opened}
          onClick={toggle}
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

/** Canais da unidade: habilitação, taxas padrão e inclusão. O foco volta ao gatilho ao fechar um editor. */
export function ChannelSettings({ channels, write, busy }: Readonly<Props>) {
  const [edit, setEdit] = useState("");
  const [error, setError] = useState("");
  const [newId, setNewId] = useState(() => crypto.randomUUID());
  const prefix = useId();
  const opener = useRef("");
  // Só um fechamento devolve o foco: um efeito atrasado da montagem não pode consumi-lo ao abrir o editor.
  const restore = useRef(false);
  function close() {
    restore.current = true;
    setEdit("");
  }
  function toggle(id: string) {
    opener.current = prefix + id + "-trigger";
    setError("");
    if (edit === id) return close();
    restore.current = false;
    setEdit(id);
  }
  useEffect(() => {
    // Um botão desabilitado não recebe foco: espera a gravação terminar.
    if (!restore.current || edit || busy) return;
    document.getElementById(opener.current)?.focus();
    restore.current = false;
  }, [edit, busy]);
  async function add(name: string) {
    await write(newId, { name, active: true });
    opener.current = prefix + newId + "-trigger";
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
            toggle={() => toggle(c.id)}
            close={close}
            fail={setError}
          />
        ))}
      </div>
      <button
        id={prefix + "new-trigger"}
        type="button"
        aria-expanded={edit === "new"}
        aria-controls={edit === "new" ? prefix + "-new" : undefined}
        disabled={busy}
        onClick={() => toggle("new")}
      >
        Adicionar canal
      </button>
      {edit === "new" && <NewChannel id={prefix + "-new"} channels={channels} busy={busy} add={add} cancel={close} />}
      {error && <p role="alert">{error}</p>}
    </>
  );
}
