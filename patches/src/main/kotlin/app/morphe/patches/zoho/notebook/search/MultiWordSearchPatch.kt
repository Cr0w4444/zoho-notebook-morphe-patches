package app.morphe.patches.zoho.notebook.search

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.zoho.notebook.shared.Constants.COMPATIBILITY_ZOHO_NOTEBOOK

private fun stringHelper(definingClass: String, name: String) = Fingerprint(
    definingClass = definingClass,
    name = name,
    returnType = "Ljava/lang/String;",
    parameters = listOf("Ljava/lang/String;")
)

/**
 * On-device search builds every text match as  COLUMN LIKE '%<query>%'  and passes
 * the query through one of these escaping helpers first (they only double up ' ):
 *
 * - DataHelper.handleSqlQueryString      : main note search (content + title), notebooks, groups
 * - ZNoteDataHelper.handleSqlQueryString : note/notebook search in the data layer
 * - ZQueryHelper.escapeLikeArg           : notebook / group / board title searches
 *
 * Every call site of all three feeds a LIKE clause. None is used for an exact = match.
 * (ZQueryHelper.handleSqlQueryString also exists but is never called.)
 *
 * Hooking the start of each helper to trim the query and turn whitespace runs into
 * the LIKE wildcard % makes "grocery milk" become  LIKE '%grocery%milk%' , so the words
 * can be far apart, as long as they appear in that order.
 * The original ' escaping still runs afterwards, so the query can't break out of the
 * SQL string.
 *
 * Online search goes to Zoho's server API and isn't affected.
 */
@Suppress("unused")
val multiWordSearchPatch = patch(
    name = "Multi-word search",
    description = "On-device search matches multiple words even when they aren't next to each " +
            "other (\"grocery milk\" finds \"grocery list: milk\"). Words must appear in the " +
            "order typed. Online search uses Zoho's servers and is unaffected."
) {
    compatibleWith(COMPATIBILITY_ZOHO_NOTEBOOK)

    execute {
        listOf(
            stringHelper("Lcom/zoho/notebook/helper/DataHelper;", "handleSqlQueryString"),
            stringHelper("Lcom/zoho/notebook/nb_data/helper/ZNoteDataHelper;", "handleSqlQueryString"),
            stringHelper("Lcom/zoho/notebook/nb_data/helper/ZQueryHelper;", "escapeLikeArg"),
        ).forEach { fingerprint ->
            // All three have .locals >= 2 and assign v0/v1 before reading them,
            // so both are free at index 0. p1 is the query string.
            fingerprint.method.addInstructions(
                0,
                """
                    if-eqz p1, :morphe_skip_multiword
                    invoke-virtual { p1 }, Ljava/lang/String;->trim()Ljava/lang/String;
                    move-result-object p1
                    const-string v0, "\\s+"
                    const-string v1, "%"
                    invoke-virtual { p1, v0, v1 }, Ljava/lang/String;->replaceAll(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
                    move-result-object p1
                    :morphe_skip_multiword
                    nop
                """
            )
        }
    }
}
