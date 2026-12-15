import React, { useRef, useState } from "react";
import { useLastAction } from "@erp/shared/ui/EntryArea";
import { StatusLine } from "@erp/shared/ui/StatusLine";

/**
 * A confirmação da exclusão ou do estorno, que tira da tela o botão que a pediu: ela aparece junto do título da lista, que
 * recebe o foco, enquanto for a última ação da tela.
 */
export function useOutcome() {
  const title = useRef<HTMLHeadingElement>(null);
  const action = useLastAction();
  const [text, setText] = useState("");
  const announce = (done: string) => {
    setText(done);
    action.claim(done);
    title.current?.focus();
  };
  return { title, announce, line: action.visible(text) ? <StatusLine>{text}</StatusLine> : null };
}
