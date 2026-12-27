package ua.obs.ticket.domain;

public enum MessageType {

    SIGN_BANK_CEP_STATEMENT("Отримати виписку з КЕП банку", "Sign bank CEP statement"),
    SIGN_DOCUMENT("Підписання документа", "Sign document"),
    PROVIDE_DOCUMENTS("Надати документи", "Provide documents"),
    CONFIRM("Підтвердити", "Confirm"),
    QUESTION("Питання", "Question"),
    CREDIT("Заявка на кредит", "Credit application"),
    DEPOSITS("Питання по депозитах", "Deposits"),
    USERS("Питання по користувачах", "Users"),
    PAYMENTS("Питання/дії по платежах", "Payments"),
    EMERGENCY("Термінове", "Emergency"),
    GENERAL("Загальне", "General");

    private final String ukrName;
    private final String engName;

    MessageType(String ukrName, String engName) {
        this.ukrName = ukrName;
        this.engName = engName;
    }

    public String getUkrName() {
        return ukrName;
    }

    public String getEngName() {
        return engName;
    }
}
