import { useRef, useState } from "react";
import { ApiError, Status, type ApiClient } from "@erp/shared/api/http";
import { saveDirectoryEntry } from "../api";
import {
  administrationError,
  heldByAnother,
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
  /** Sem `revision`, a exclusão (a do setor) vai sem revisão. */
  item?: { id: string; revision?: number };
  data?:
    | PersonInput
    | TeamInput
    | ProfileInput
    | { name: string; productionStep: boolean }
    | Partial<Pick<DirectorySector, "productionStep" | "parameters">>;
};

type Entry = { id: string; body?: object; revision?: number };

/** Campo do formulário que a recusa do servidor cita, pelo texto dela (o `name` do campo). */
const citedFields: [RegExp, string][] = [
  [/\bnome\b/i, "name"],
  [/\blogin\b/i, "login"],
  [/e-mail/i, "email"],
  [/papel de administrador|única pessoa administradora/i, "administrator"],
];

/**
 * Campos que o servidor recusou (duplicado, em uso ou inválido), e não a ficha desatualizada: "Login ou e-mail em uso"
 * marca os dois; a recusa da senha cita o login só para dizer que a senha não pode ser igual a ele (dia na fábrica, A1-13).
 */
function refusedFields(error: unknown) {
  const message = error instanceof ApiError && error.refused ? (error.serverMessage ?? "") : "";
  if (/senha/i.test(message)) return ["password"];
  return citedFields.filter(([cites]) => cites.test(message)).map(([, field]) => field);
}

/**
 * A recusa de validação se corrige no formulário, e a gravação que outra pessoa segurou se repete nele: recarregar os
 * cadastros só ajuda no conflito de revisão e afins, e descartaria o que foi marcado.
 */
function correctable(error: unknown, fields: string[]) {
  const status = error instanceof ApiError ? error.status : undefined;
  return heldByAnother(error) || fields.length > 0 || status === Status.BAD_REQUEST || status === Status.UNPROCESSABLE;
}

/** New entries use the client id; edits and deletions send the revision the screen showed. */
function commandEntry({ mode, item, data }: DirectoryCommand, createId: string): Entry | undefined {
  if (mode === "create") return { id: createId, body: { ...data } };
  if (mode === "delete") return item && { id: item.id, revision: item.revision };
  return item && { id: item.id, body: { ...data, revision: item.revision } };
}

/** Screen navigation and directory commands; each command waits for the server and rereads the directory. */
export function useAdministration(api: ApiClient, refresh: () => void, start: Screen = "people") {
  const [screen, setScreen] = useState<Screen>(start);
  const [personId, setPersonId] = useState("");
  const [teamId, setTeamId] = useState("");
  const [profileId, setProfileId] = useState("");
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState("");
  const [fault, setFault] = useState(false);
  // Campos que o servidor recusou num cadastro: ficam marcados até um deles mudar (revalidação R3AN02, dia na fábrica A1-13).
  const [refused, setRefused] = useState<{ kind: DirectoryKind; fields: string[] } | null>(null);
  // A falha que recarregar os cadastros pode resolver (revisão, cadastro sumido, servidor fora); a de validação, não.
  const [reloadable, setReloadable] = useState(false);
  // Chave de reenvio da criação: a mesma até o servidor confirmar, para o reenvio devolver o que ela gravou.
  const createId = useRef(crypto.randomUUID());
  const pending = useRef(false);
  // Onde o foco para ao escolher uma pessoa ou voltar a uma lista; `visit` muda até na escolha repetida.
  const [arrival, setArrival] = useState({ id: "", visit: 0 });
  const arrive = (id: string) => setArrival((last) => ({ id, visit: last.visit + 1 }));
  function open(next: Screen, landing = "") {
    if (pending.current) return;
    // Quem desiste de um cadastro novo volta ao botão que o abriu, e não ao último cadastro editado.
    arrive(landing && screen.startsWith("new") ? "new" : landing);
    if (next === "newPerson" || next === "newTeam" || next === "newProfile") createId.current = crypto.randomUUID();
    setFault(false);
    setMessage("");
    setRefused(null);
    setScreen(next);
  }
  /** A tela recusou antes de enviar: o aviso do comando anterior sai, para não dizer que algo foi confirmado. */
  function clearMessage() {
    setMessage("");
    setFault(false);
  }
  function select(id: string) {
    setPersonId(id);
    arrive(id);
    setMessage("");
    setRefused(null);
    setFault(false);
  }
  /** O comando falhou: o aviso, os campos recusados e se recarregar os cadastros ajuda. */
  function refuse(error: unknown, kind: DirectoryKind, mode: DirectoryCommand["mode"]) {
    const fields = refusedFields(error);
    setFault(true);
    setReloadable(!correctable(error, fields));
    setMessage(administrationError(error, kind, mode === "delete" ? mode : undefined));
    setRefused(fields.length ? { kind, fields } : null);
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
    setRefused(null);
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
      refuse(error, kind, mode);
      return false;
    } finally {
      pending.current = false;
      setBusy(false);
    }
  }
  /** O campo recusado [field] de [kind] mudou: a marca dos campos e a recusa saem. */
  function edited(kind: DirectoryKind, field = "name") {
    if (refused?.kind !== kind || !refused.fields.includes(field)) return;
    setRefused(null);
    setFault(false);
    setMessage("");
  }
  /** Os campos de [kind] que o servidor recusou, a frase dele e como avisar que um deles mudou. */
  const refusal = (kind: DirectoryKind) => ({
    fields: refused?.kind === kind ? refused.fields : [],
    reason: message,
    edited: (field: string) => edited(kind, field),
  });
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
    reloadable: fault && reloadable,
    refusedName: refused?.fields.includes("name") ? refused.kind : null,
    refusal,
    edited,
    clearMessage,
    arrival,
    open,
    select,
    submit,
  };
}

export type Administration = ReturnType<typeof useAdministration>;
