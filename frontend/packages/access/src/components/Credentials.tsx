import { textLimits } from "@erp/shared/domain/textLimits";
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
        pattern={String.raw`\s*(?=\S).{0,${textLimits.recordName - 1}}\S\s*`}
        defaultValue={person?.name}
        error={`Informe o nome do usuário. Use até ${textLimits.recordName} caracteres.`}
      />
      <PersonField
        refusal={refusal}
        label="Login"
        name="login"
        required={!preserveLogin}
        pattern={String.raw`\s*[a-z0-9._\-]{3,${textLimits.login}}\s*`}
        maxLength={textLimits.login}
        autoCapitalize="none"
        spellCheck={false}
        autoComplete="off"
        defaultValue={person?.login}
        help={preserveLogin ? "Deixe em branco para manter o login atual." : undefined}
        error={`Use no login de 3 a ${textLimits.login} letras minúsculas sem acento, números, ponto, hífen ou sublinhado.`}
      />
      <PersonField
        refusal={refusal}
        label="E-mail"
        name="email"
        type="email"
        maxLength={textLimits.email}
        autoCapitalize="none"
        spellCheck={false}
        autoComplete="off"
        defaultValue={person?.email}
        help={
          "Opcional. É para ele que vai o link de “Esqueceu sua senha?”. Sem e-mail, um administrador redefine a senha de quem " +
          "não administra nenhuma unidade; quem administra alguma a recupera com quem opera o login. " +
          "O e-mail de um administrador só pode ser trocado por ele mesmo."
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
        maxLength={textLimits.password}
        help={
          (person ? "Deixe em branco para manter a senha atual. " : "") +
          `Use de 12 a ${textLimits.password} caracteres. ` +
          "O usuário deverá trocar a senha temporária no próximo acesso." +
          (person?.administrator ? " A senha de um administrador só pode ser trocada por ele mesmo." : "")
        }
        error={`Informe uma senha temporária de 12 a ${textLimits.password} caracteres.`}
      />
    </div>
  );
}
