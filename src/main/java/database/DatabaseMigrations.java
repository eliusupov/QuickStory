package database;

import liquibase.Liquibase;
import liquibase.Scope;
import liquibase.UpdateSummaryOutputEnum;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import liquibase.ui.LoggerUIService;
import tools.DatabaseConnection;

import java.sql.Connection;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Apply changes to the database so that the server and database work in harmony.
 *
 * @author Ponk
 */
public class DatabaseMigrations {
    private static final String ROOT_CHANGELOG_FILE = "db/changelog-root.xml";
    private static final Logger LIQUIBASE_LOG = Logger.getLogger("liquibase"); // held: java.util.logging keeps loggers weakly, so a dropped one forgot its level and logged INFO again

    public static void runDatabaseMigrations() {
        suppressLiquibaseLogs();
        runLiquibaseUpdate();
    }

    private static void suppressLiquibaseLogs() {
        LIQUIBASE_LOG.setLevel(Level.WARNING);
    }

    private static void runLiquibaseUpdate() {
        try (Connection connection = DatabaseConnection.getConnection()) {
            liquibase.database.DatabaseConnection databaseConnection = new JdbcConnection(connection);
            Liquibase liquibase = new Liquibase(ROOT_CHANGELOG_FILE, new ClassLoaderResourceAccessor(),
                    databaseConnection);
            liquibase.setShowSummaryOutput(UpdateSummaryOutputEnum.LOG);
            Scope.child(Scope.Attr.ui, new LoggerUIService(), liquibase::update); // its console lines ("Running Changeset", "Update has been successful") go to the quiet logger
        } catch (Exception e) {
            throw new RuntimeException("Failed to run database migrations", e);
        }
    }
}
