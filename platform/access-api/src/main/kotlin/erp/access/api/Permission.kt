package erp.access.api

import erp.shared.kernel.Keyed

/**
 * Permissão do catálogo: ação de um módulo (`<módulo>.<ação>`) ou campo protegido (`<módulo>.data.<campo>`).
 * A chave é o texto gravado nas regras das pessoas, equipes e perfis e enviado à interface; no código, só a constante.
 * `PermissionKeysTest` falha se um texto com cara de chave aparecer fora daqui sem existir no catálogo.
 */
enum class Permission(override val key: String) : Keyed {
    ORDERS_OPEN("orders.open"),
    ORDERS_CREATE("orders.create"),
    ORDERS_RELEASE("orders.release"),
    ORDERS_RECEIVE("orders.receive"),
    ORDERS_CORRECT("orders.correct"),
    ORDERS_CLOSE("orders.close"),
    ORDERS_COSTS("orders.data.costs"),
    ORDERS_PEOPLE("orders.data.people"),

    BOARD_OPEN("board.open"),
    BOARD_REPORT("board.report"),
    BOARD_REVERSE("board.reverse"),
    BOARD_COSTS("board.data.costs"),
    BOARD_PRICES("board.data.prices"),
    BOARD_MARGIN("board.data.margin"),
    BOARD_PEOPLE("board.data.people"),

    COSTS_OPEN("costs.open"),
    COSTS_SIMULATE("costs.simulate"),
    COSTS_WRITE("costs.write"),
    COSTS_COSTS("costs.data.costs"),
    COSTS_PRICES("costs.data.prices"),
    COSTS_MARGIN("costs.data.margin"),

    TEAM_OPEN("team.open"),
    TEAM_PEOPLE("team.data.people"),

    DASHBOARD_OPEN("dashboard.open"),
    DASHBOARD_MANAGEMENT("dashboard.data.management"),
    DASHBOARD_COSTS("dashboard.data.costs"),
    DASHBOARD_PRICES("dashboard.data.prices"),
    DASHBOARD_PEOPLE("dashboard.data.people"),

    PRODUCTIVITY_OPEN("productivity.open"),
    PRODUCTIVITY_MAINTAIN("productivity.maintain"),
    PRODUCTIVITY_MACHINES("productivity.machines"),
    PRODUCTIVITY_PEOPLE("productivity.data.people"),

    PLANNING_OPEN("planning.open"),
    PLANNING_WRITE("planning.write"),

    OUTSOURCING_OPEN("outsourcing.open"),
    OUTSOURCING_WRITE("outsourcing.write"),
    OUTSOURCING_COSTS("outsourcing.data.costs"),
    OUTSOURCING_PRICES("outsourcing.data.prices"),

    PURCHASES_OPEN("purchases.open"),
    PURCHASES_WRITE("purchases.write"),
    PURCHASES_PRICES("purchases.data.prices"),

    SALES_OPEN("sales.open"),
    SALES_WRITE("sales.write"),
    SALES_PRICES("sales.data.prices"),
    SALES_MARGIN("sales.data.margin"),
    SALES_PEOPLE("sales.data.people"),

    ENGINEERING_OPEN("engineering.open"),
    ENGINEERING_EDIT("engineering.edit"),
    ENGINEERING_PUBLISH("engineering.publish"),
    ENGINEERING_PEOPLE("engineering.data.people"),

    STOCK_OPEN("stock.open"),
    STOCK_WRITE("stock.write"),
    STOCK_COSTS("stock.data.costs"),
    STOCK_PEOPLE("stock.data.people"),

    FINANCE_OPEN("finance.open"),

    ADMIN_OPEN("admin.open"),
    ;

    /** Módulo dono da chave (`orders`, `costs`...). */
    val module: String get() = key.substringBefore('.')

    override fun toString() = key
}
