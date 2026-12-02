/**
 * Rótulos das ações operacionais concedidas por pessoa. O catálogo vem de `operational_action`
 * (migrações V29 e V43); um teste confere que toda ação do catálogo tem rótulo.
 */
export const actionLabels: Record<string, string> = {
  "production.read": "Consultar produção",
  "production.create": "Criar OS",
  "production.release": "Liberar OS",
  "production.report": "Apontar produção",
  "production.receive": "Conferir kits",
  "production.correct": "Corrigir conferência",
  "production.close": "Encerrar OS",
  "stock.read": "Consultar estoque",
  "stock.write": "Lançar estoque",
  "sales.read": "Consultar vendas",
  "sales.write": "Registrar vendas",
  "purchases.read": "Consultar compras",
  "purchases.write": "Registrar compras",
  "outsourcing.read": "Consultar remessas",
  "outsourcing.write": "Movimentar remessas",
  "planning.read": "Consultar planejamento",
  "planning.write": "Movimentar peças",
  "costs.read": "Simular custos e preços",
  "costs.write": "Configurar canais, taxas e preços de referência",
  "dashboard.read": "Ver painel do turno",
  "dashboard.management": "Consultar valores de Gestão no painel",
  "access.operations": "Administrar permissões operacionais",
};

export function actionLabel(action: string): string {
  return actionLabels[action] ?? action;
}
