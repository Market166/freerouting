package app.freerouting.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import app.freerouting.Freerouting;
import app.freerouting.TestFixtures;
import app.freerouting.board.facade.RoutingBoard;
import app.freerouting.board.model.items.Item;
import app.freerouting.board.model.items.Pin;
import app.freerouting.board.model.items.Trace;
import app.freerouting.board.model.structure.FixedState;
import app.freerouting.core.RoutingJob;
import app.freerouting.geometry.planar.IntVector;
import app.freerouting.io.BoardReadResult;
import app.freerouting.io.specctra.DsnTestFixtures;
import app.freerouting.logger.FRLogger;
import app.freerouting.rules.Net;
import app.freerouting.rules.NetClass;
import app.freerouting.settings.GlobalSettings;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Covers the structural load checksum and the opt-in counterpart comparison. */
class HeadlessBoardManagerLoadChecksumTest {

  @TempDir Path tempDir;

  @Test
  void digestChangesWhenDefaultTraceWidthChanges() throws Exception {
    RoutingBoard board = DsnTestFixtures.loadBoard("Issue026-J2_reference.dsn");
    long before = HeadlessBoardManager.calculateStructuralChecksum(board);

    int currentWidth = board.rules.getDefaultNetClass().getTraceHalfWidth(0);
    board.rules.setDefaultTraceHalfWidths(currentWidth + 1);

    assertNotEquals(
        before,
        HeadlessBoardManager.calculateStructuralChecksum(board),
        "a default trace-width change must change the digest");
  }

  @Test
  void digestChangesWhenClearanceMatrixChanges() throws Exception {
    RoutingBoard board = DsnTestFixtures.loadBoard("Issue026-J2_reference.dsn");
    long before = HeadlessBoardManager.calculateStructuralChecksum(board);

    int currentValue = board.rules.clearanceMatrix.getValue(0, 0, 0, false);
    board.rules.clearanceMatrix.setValue(0, 0, currentValue + 100);

    assertNotEquals(
        before,
        HeadlessBoardManager.calculateStructuralChecksum(board),
        "a clearance-matrix change must change the digest");
  }

  @Test
  void digestChangesWhenItemFixedStateChanges() throws Exception {
    RoutingBoard board = DsnTestFixtures.loadBoard("Issue026-J2_reference.dsn");
    long before = HeadlessBoardManager.calculateStructuralChecksum(board);

    Item item = firstTraceOrPin(board);
    item.setFixedState(
        item.getFixedState() == FixedState.USER_FIXED
            ? FixedState.SHOVE_FIXED
            : FixedState.USER_FIXED);

    assertNotEquals(
        before,
        HeadlessBoardManager.calculateStructuralChecksum(board),
        "an item fixed-state change must change the digest");
  }

  @Test
  void digestChangesWhenItemClearanceClassChanges() throws Exception {
    RoutingBoard board = DsnTestFixtures.loadBoard("Issue026-J2_reference.dsn");
    int newClassIndex = board.rules.clearanceMatrix.getClassCount();
    assertTrue(
        board.rules.clearanceMatrix.appendClass("digest-clearance-class"),
        "test clearance class must be appended");
    long before = HeadlessBoardManager.calculateStructuralChecksum(board);

    firstTraceOrPin(board).setClearanceClassIndex(newClassIndex);

    assertNotEquals(
        before,
        HeadlessBoardManager.calculateStructuralChecksum(board),
        "an item clearance-class change must change the digest");
  }

  @Test
  void digestChangesWhenNetClassAssignmentChanges() throws Exception {
    RoutingBoard board = DsnTestFixtures.loadBoard("Issue026-J2_reference.dsn");
    NetClass newClass =
        board.rules.netClasses.append(board.layerStructure, board.rules.clearanceMatrix);
    newClass.setName("digest-net-class");
    long before = HeadlessBoardManager.calculateStructuralChecksum(board);

    Net net = board.rules.nets.get(1);
    assertTrue(net != null, "fixture must have at least one net");
    net.setClass(newClass);

    assertNotEquals(
        before,
        HeadlessBoardManager.calculateStructuralChecksum(board),
        "a net-class assignment change must change the digest");
  }

  @Test
  void structuralChecksumIsStableAcrossLoadsAndChangesWhenAnItemMoves() throws Exception {
    RoutingBoard first = DsnTestFixtures.loadBoard("Issue026-J2_reference.dsn");
    RoutingBoard second = DsnTestFixtures.loadBoard("Issue026-J2_reference.dsn");

    long baseline = HeadlessBoardManager.calculateStructuralChecksum(first);
    assertEquals(
        baseline,
        HeadlessBoardManager.calculateStructuralChecksum(second),
        "two loads of the same board must produce the same digest");

    Item movingItem =
        first.getItems().stream()
            .filter(Trace.class::isInstance)
            .findFirst()
            .orElseGet(
                () ->
                    first.getItems().stream()
                        .filter(Pin.class::isInstance)
                        .findFirst()
                        .orElseThrow());
    movingItem.translateBy(new IntVector(1000, 0));

    assertNotEquals(
        baseline,
        HeadlessBoardManager.calculateStructuralChecksum(first),
        "moving an item must change the digest");
  }

  @Test
  void counterpartComparisonIsOffByDefaultAndCanBeEnabledByFlag() throws Exception {
    copyFixture("Issue026-J2_reference.dsn", "board.dsn");
    copyFixture("Issue368-CorneyIslandWireless_input_design.json", "board.json");

    String defaultLogs = loadAndCollectLogs(false);
    assertFalse(
        defaultLogs.contains("Counterpart comparison"),
        "the counterpart comparison must not run by default");

    String enabledLogs = loadAndCollectLogs(true);
    assertTrue(
        enabledLogs.contains("Counterpart comparison"),
        "feature_flags.compare_counterpart_on_load must enable the comparison");

    assertFalse(new GlobalSettings().featureFlags.compareCounterpartOnLoad, "off by default");
  }

  private void copyFixture(String fixtureName, String targetName) throws Exception {
    Files.copy(TestFixtures.resolvePath(fixtureName), tempDir.resolve(targetName));
  }

  private static Item firstTraceOrPin(RoutingBoard board) {
    return board.getItems().stream()
        .filter(item -> item instanceof Trace || item instanceof Pin)
        .findFirst()
        .orElseThrow(() -> new AssertionError("fixture must contain a trace or a pin"));
  }

  private String loadAndCollectLogs(boolean compareCounterpart) throws Exception {
    GlobalSettings settings = new GlobalSettings();
    settings.featureFlags.compareCounterpartOnLoad = compareCounterpart;
    assertEquals(compareCounterpart, HeadlessBoardManager.isCounterpartComparisonEnabled(settings));

    GlobalSettings previousSettings = GlobalSettings.current();
    GlobalSettings previousFreeroutingSettings = Freerouting.globalSettings;
    try {
      GlobalSettings.setCurrent(settings);
      Freerouting.globalSettings = settings;
      FRLogger.getLogEntries().clear();

      Path design = tempDir.resolve("board.dsn");
      RoutingJob job = new RoutingJob();
      job.setInput(design.toFile());
      HeadlessBoardManager manager = new HeadlessBoardManager(job);
      try (InputStream input = Files.newInputStream(design)) {
        BoardReadResult result = manager.loadFromSpecctraDsn(input, null, null);
        assertTrue(
            result instanceof BoardReadResult.Success
                || result instanceof BoardReadResult.OutlineMissing,
            "fixture must load: " + result);
      }
      assertTrue(manager.getRoutingBoard() != null);
      manager.getRoutingBoard().awaitPostLoad();
      return FRLogger.getLogEntries().getAsString();
    } finally {
      GlobalSettings.setCurrent(previousSettings);
      Freerouting.globalSettings = previousFreeroutingSettings;
    }
  }
}
