import type { Person } from "../domain/administration";
import { PersonField, type FieldRefusal } from "./EditorParts";

/** Nome, login, e-mail e senha temporária da ficha; o campo que o servidor recusou fica marcado até mudar. */
export function Credentials({ person, refusal }: Readonly<{ person?: Person; refusal: FieldRefusal }>) {
  const preserveLogin = person?.login === "";
  return (
    <div className="ua-grid">
      <PersonField
        refusal={refusal}
        label="Nome"
        name="name"
        required
        pattern="\s*\S(.{0,126}\S)?\s*"
        defaultValue={person?.name}
        error="Informe o nome do usuário. Use até 128 caracteres."
      />
      <PersonField
        refusal={refusal}
        label="Login"
        name="login"
        required={!preserveLogin}
        pattern="\s*[a-z0-9._\-]{3,64}\s*"
        maxLength={64}
        autoCapitalize="none"
        spellCheck={false}
        autoComplete="off"
        defaultValue={person?.login}
        help={preserveLogin ? "Deixe em branco para manter o login atual." : undefined}
        error="Use no login de 3 a 64 letras minúsculas sem acento, números, ponto, hífen ou sublinhado."
      />
      <PersonField
        refusal={refusal}
        label="E-mail"
        name="email"
        type="email"
        maxLength={254}
        autoCapitalize="none"
        spellCheck={false}
        autoComplete="off"
        defaultValue={person?.email}
        help={
          "Opcional. É para ele que vai o link de “Esqueceu sua senha?”; " +
          (person?.administrator
            ? "sem e-mail, a senha perdida de um administrador se recupera com quem opera o login. O e-mail de um administrador só pode ser trocado por ele mesmo."
            : "sem e-mail, só um administrador redefine a senha.")
        }
        error="Informe um e-mail válido ou deixe em branco."
      />
      <PersonField
        refusal={refusal}
        label="Senha temporária"
        name="password"
        type="password"
        autoComplete="new-password"
        required={!person}
        minLength={12}
        maxLength={128}
        help={
          (person ? "Deixe em branco para manter a senha atual. " : "") +
          "Use de 12 a 128 caracteres. O usuário deverá trocar a senha temporária no próximo acesso." +
          (person?.administrator ? " A senha de um administrador só pode ser trocada por ele mesmo." : "")
        }
        error="Informe uma senha temporária de 12 a 128 caracteres."
      />
    </div>
  );
}
