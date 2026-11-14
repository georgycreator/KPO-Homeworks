package ru.hse.pos.infrastructure.export;

/** Узкие тесты защиты экспортных ячеек от формульной интерпретации. */
public final class CsvExportWriterTests {
    private CsvExportWriterTests() { }

    public static void run() {
        assertProtected("=1+1");
        assertProtected("+1+1");
        assertProtected("-1+1");
        assertProtected("@SUM(1+1)");
        assertProtected("  =1+1");
        assertProtected("\u00A0=1+1");
        assertProtected("\t=1+1");
        assertProtected("\r=1+1");
        assertProtected("\n=1+1");
        if (!CsvExportWriter.protectFormula("ordinary text").equals("ordinary text")) {
            throw new AssertionError("Обычный текст не должен изменяться при экспорте");
        }
        if (!CsvExportWriter.protectFormula("").isEmpty()) {
            throw new AssertionError("Пустая строка не должна изменяться при экспорте");
        }
    }

    private static void assertProtected(String value) {
        String protectedValue = CsvExportWriter.protectFormula(value);
        if (!protectedValue.equals("'" + value)) {
            throw new AssertionError("Опасное начало должно получить защитный апостроф: "
                    + printable(value) + "; получено: " + printable(protectedValue));
        }
    }

    private static String printable(String value) {
        return value.replace("\t", "<TAB>").replace("\r", "<CR>")
                .replace("\n", "<LF>").replace("\u00A0", "<NBSP>");
    }
}
