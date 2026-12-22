import React, { useId } from "react";
import { AmountInput } from "@erp/shared/ui/AmountInput";

type Props = Omit<React.ComponentProps<typeof AmountInput>, "aria-invalid"> & {
  label: string;
  /** A recusa deste campo, logo abaixo dele; toma o lugar da dica. */
  error?: string;
  hint?: string;
};

/** Um valor da grade `cost-fields`: rótulo, campo e recusa em três linhas comuns, para os botões ao lado não desalinharem. */
export function CostField({ label, error, hint, ...input }: Readonly<Props>) {
  const noteId = useId();
  const note = error ?? hint;
  return (
    <div>
      <label>
        {label}
        <AmountInput {...input} aria-invalid={error !== undefined} aria-describedby={note ? noteId : undefined} />
      </label>
      {note && (
        <p id={noteId} className={error ? "field-error" : undefined} role={error ? "alert" : undefined}>
          {note}
        </p>
      )}
    </div>
  );
}
