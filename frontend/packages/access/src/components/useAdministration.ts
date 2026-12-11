import { useRef, useState } from "react";
import { ApiError, type ApiClient } from "@erp/shared/api/http";
import { saveDirectoryEntry } from "../api";
import {
  administrationError,
  type DirectoryKind,
  type DirectorySector,
  type PersonInput,
  type ProfileInput,
  type Screen,
  type TeamInput,
} from "../domain/administration";

export type DirectoryCommand = {
  kind: DirectoryKind;
  mode: "create" | "edit" | "delete";
  /** Sem `revision` (setor), a exclusão vai sem revisão. */
  item?: { id: string; revision?: number };
  data?:
    | PersonInput
    | TeamInput
    | ProfileInput
    | { name: string; productionStep: boolean }
    | Partial<Pick<DirectorySector, "productionStep" | "cutting" | "parameters">>;
};

type Entry = { id: string; body?: object; revision?: number };

/** [kind] quando o servidor recusou o nome (duplicado ou inválido), e não a ficha desatualizada ou outro dado. */
function nameRefusal(error: unknown, kind: DirectoryKind) {
  const named = error instanceof ApiError && error.refused && /\bnome\b/i.test(error.serverMessage ?? "");
  return named ? kind : null;
}

/** New entries use the client id; edits and deletions send the revision the screen showed. */
function commandEntry({ mode, item, data }: DirectoryCommand, createId: string): Entry | undefined {
  if (mode === "create") return { id: createId, body: { ...data } };
  if (mode === "delete") return item && { id: item.id, revision: item.revision };
  return item && { id: item.id, body: { ...data, revision: item.revision } };
}

/** Screen navigation and directory commands; each command waits for the server and rereads the directory. */
export function useAdministration(api: ApiClient, refresh: () => void) {
  const [screen, setScreen] = useState<Screen>("people");
  const [personId, setPersonId] = useState("");
  const [teamId, setTeamId] = useState("");
  const [profileId, setProfileId] = useState("");
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState("");
  const [fault, setFault] = useState(false);
  // Cadastro cujo nome o servidor recusou (duplicado ou inválido): o campo fica marcado até o nome mudar (revalidação R3AN02).
  const [refusedName, setRefusedName] = useState<DirectoryKind | null>(null);
  // Chave de reenvio da criação: a mesma até o servidor confirmar, para o reenvio devolver o que ela gravou.
  const createId = useRef(crypto.randomUUID());
  const pending = useRef(false);
  function open(next: Screen) {
    if (pending.current) return;
    if (next === "newPerson" || next === "newTeam" || next === "newProfile") createId.current = crypto.randomUUID();
    setFault(false);
    setMessage("");
    setScreen(next);
  }
  function select(id: string) {
    setPersonId(id);
    setMessage("");
    setFault(false);
  }
  /** Envia o comando; responde se o servidor confirmou. */
  async function submit({ kind, mode, item, data }: DirectoryCommand) {
    if (pending.current) return false;
    const entry = commandEntry({ kind, mode, item, data }, createId.current);
    if (!entry) return false;
    const { id, body, revision } = entry;
    pending.current = true;
    setBusy(true);
    setFault(false);
    setMessage("");
    setRefusedName(null);
    try {
      const saved = await saveDirectoryEntry(api, { kind, mode, id, body, revision });
      if (mode === "create") createId.current = crypto.randomUUID();
      // Pessoa nova: o servidor escolhe o id; o enviado é só a chave de reenvio.
      if (kind === "people") setPersonId(mode === "delete" ? "" : ((saved as { id?: string } | undefined)?.id ?? id));
      setMessage(mode === "delete" ? "Exclusão confirmada." : "Alterações confirmadas.");
      // O setor é cadastrado na tela de equipes e volta para ela.
      setScreen(kind === "sectors" ? "teams" : kind);
      refresh();
      return true;
    } catch (error) {
      setFault(true);
      setMessage(administrationError(error, kind, mode === "delete" ? mode : undefined));
      setRefusedName(nameRefusal(error, kind));
      return false;
    } finally {
      pending.current = false;
      setBusy(false);
    }
  }
  /** O nome recusado de [kind] mudou: a marca do campo e a recusa saem. */
  function edited(kind: DirectoryKind) {
    if (refusedName !== kind) return;
    setRefusedName(null);
    setFault(false);
    setMessage("");
  }
  return {
    screen,
    personId,
    setPerson: setPersonId,
    teamId,
    setTeam: setTeamId,
    profileId,
    setProfile: setProfileId,
    busy,
    message,
    fault,
    refusedName,
    edited,
    open,
    select,
    submit,
  };
}

export type Administration = ReturnType<typeof useAdministration>;
