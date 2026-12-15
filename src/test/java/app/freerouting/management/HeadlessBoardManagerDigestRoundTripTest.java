package app.freerouting.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import app.freerouting.board.facade.RoutingBoard;
import app.freerouting.board.model.items.Item;
import app.freerouting.board.model.items.Pin;
import app.freerouting.board.model.items.Trace;
import app.freerouting.board.model.structure.Component;
import app.freerouting.board.model.structure.FixedState;
import app.freerouting.core.library.LogicalPart;
import app.freerouting.core.library.Package;
import app.freerouting.geometry.planar.FloatPoint;
import app.freerouting.io.BoardReadResult;
import app.freerouting.io.specctra.DsnReader;
import app.freerouting.io.specctra.DsnTestFixtures;
import app.freerouting.io.specctra.DsnWriter;
import app.freerouting.rules.Net;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;

/**
 * Acceptance test for the structural digest: a mutation that the DSN writer persists must still be
 * visible after saving and reloading the board, and must also change the old DSN checksum.
 *
 * <p>A one-sided "original vs reloaded" comparison is not usable because the DSN writer/parser is
 * not idempotent: an unmutated save/reload already changes both the structural digest and the old
 * DSN checksum. Each case therefore compares a mutated board with an unmutated board through the
 * same save/reload pipeline, which isolates the mutation itself.
 */
class HeadlessBoardManagerDigestRoundTripTest {

  private static final String FIXTURE = "Issue187-processor.Z80.dsn";

  @Test
  void everyPersistedMutationChangesTheDigestAfterDsnRoundTrip() throws Exception {
    List<DigestCase> cases = new ArrayList<>();
    cases.add(
        new DigestCase(
            "default trace width",
            HeadlessBoardManagerDigestRoundTripTest::changeDefaultTraceWidth));
    cases.add(
        new DigestCase(
            "clearance matrix", HeadlessBoardManagerDigestRoundTripTest::changeClearanceMatrix));
    cases.add(
        new DigestCase(
            "item fixed state", HeadlessBoardManagerDigestRoundTripTest::changeItemFixedState));
    cases.add(
        new DigestCase(
            "item clearance class",
            HeadlessBoardManagerDigestRoundTripTest::changeItemClearanceClass));
    cases.add(
        new DigestCase(
            "net minimum trace length", HeadlessBoardManagerDigestRoundTripTest::changeNetLength));
    cases.add(
        new DigestCase(
            "components flip style",
            board ->
                board.components.setFlipStyleRotateFirst(
                    !board.components.getFlipStyleRotateFirst())));
    cases.add(
        new DigestCase(
            "package pin exact location",
            HeadlessBoardManagerDigestRoundTripTest::changePackagePinExactLocation));
    cases.add(
        new DigestCase(
            "component logical part",
            HeadlessBoardManagerDigestRoundTripTest::changeComponentLogicalPart));

    for (DigestCase testCase : cases) {
      RoutingBoard baseline = DsnTestFixtures.loadBoard(FIXTURE);
      RoutingBoard mutant = DsnTestFixtures.loadBoard(FIXTURE);

      assertEquals(
          HeadlessBoardManager.calculateStructuralChecksum(baseline),
          HeadlessBoardManager.calculateStructuralChecksum(mutant),
          testCase.name() + ": two fresh loads must have the same digest");

      testCase.mutation().accept(mutant);
      assertNotEquals(
          HeadlessBoardManager.calculateStructuralChecksum(baseline),
          HeadlessBoardManager.calculateStructuralChecksum(mutant),
          testCase.name() + " must change the digest before saving");

      byte[] baselineBytes = save(baseline);
      byte[] mutantBytes = save(mutant);
      assertNotEquals(
          crc(baselineBytes),
          crc(mutantBytes),
          testCase.name() + " must change the saved DSN checksum");

      RoutingBoard baselineReloaded = reload(baselineBytes);
      RoutingBoard mutantReloaded = reload(mutantBytes);

      assertNotEquals(
          HeadlessBoardManager.calculateStructuralChecksum(baselineReloaded),
          HeadlessBoardManager.calculateStructuralChecksum(mutantReloaded),
          testCase.name() + " must survive the DSN round-trip in the structural digest");
      assertNotEquals(
          oldDsnCrc(baselineReloaded),
          oldDsnCrc(mutantReloaded),
          testCase.name() + " must survive the DSN round-trip in the old DSN checksum");
    }
  }

  private static void changeDefaultTraceWidth(RoutingBoard board) {
    int width = board.rules.getDefaultNetClass().getTraceHalfWidth(0);
    board.rules.setDefaultTraceHalfWidths(width + 100);
  }

  private static void changeClearanceMatrix(RoutingBoard board) {
    int classIndex = Math.min(1, board.rules.clearanceMatrix.getClassCount() - 1);
    int value = board.rules.clearanceMatrix.getValue(classIndex, classIndex, 0, false);
    board.rules.clearanceMatrix.setValue(classIndex, classIndex, 0, value + 100);
  }

  private static void changeItemFixedState(RoutingBoard board) {
    Item item = firstTraceOrPin(board);
    item.setFixedState(
        item.getFixedState() == FixedState.USER_FIXED
            ? FixedState.SHOVE_FIXED
            : FixedState.USER_FIXED);
  }

  private static void changeItemClearanceClass(RoutingBoard board) {
    int classCount = board.rules.clearanceMatrix.getClassCount();
    if (classCount < 2) {
      throw new IllegalStateException("fixture has fewer than two clearance classes");
    }
    Item item = firstTraceOrPin(board);
    int currentClass = item.clearanceClassIndex();
    item.setClearanceClassIndex(currentClass == 0 ? 1 : 0);
  }

  private static void changeNetLength(RoutingBoard board) {
    Net net = board.rules.nets.get(1);
    if (net == null) {
      throw new IllegalStateException("fixture has no net 1");
    }
    net.setMinimumTraceLength(1000.0);
  }

  private static void changePackagePinExactLocation(RoutingBoard board) {
    Package pkg = board.library.packages.get(1);
    if (pkg == null || pkg.pinCount() == 0) {
      throw new IllegalStateException("fixture has no package pin");
    }
    Package.Pin pin = pkg.getPin(0);
    FloatPoint old = pin.getExactRelativeLocation();
    setPrivateField(pin, "exactRelativeLocation", new FloatPoint(old.x + 0.25, old.y));
  }

  private static void changeComponentLogicalPart(RoutingBoard board) {
    Component component = firstComponent(board);
    if (component.getLogicalPart() != null) {
      component.setLogicalPart(null);
      return;
    }
    LogicalPart logicalPart =
        board.library.logicalParts.add("roundtrip-logical", new LogicalPart.PartPin[0]);
    component.setLogicalPart(logicalPart);
  }

  private static Item firstTraceOrPin(RoutingBoard board) {
    return board.getItems().stream()
        .filter(item -> item instanceof Trace || item instanceof Pin)
        .findFirst()
        .orElseThrow(() -> new AssertionError("fixture must contain a trace or a pin"));
  }

  private static Component firstComponent(RoutingBoard board) {
    var iterator = board.components.getAll().iterator();
    assertTrue(iterator.hasNext(), "fixture must contain a component");
    return iterator.next();
  }

  private static void setPrivateField(Object target, String name, Object value) {
    try {
      Field field = target.getClass().getDeclaredField(name);
      field.setAccessible(true);
      field.set(target, value);
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException("reflection failed on " + name, e);
    }
  }

  private static byte[] save(RoutingBoard board) throws Exception {
    ByteArrayOutputStream output = new ByteArrayOutputStream(1 << 20);
    DsnWriter.write(board, output, "N/A", false);
    return output.toByteArray();
  }

  private static RoutingBoard reload(byte[] design) throws Exception {
    BoardReadResult result =
        DsnReader.readBoard(new ByteArrayInputStream(design), null, null, "roundtrip.dsn");
    if (result instanceof BoardReadResult.Success success) {
      return (RoutingBoard) success.board();
    }
    if (result instanceof BoardReadResult.OutlineMissing outlineMissing) {
      return (RoutingBoard) outlineMissing.board();
    }
    throw new IllegalStateException("round-trip load failed: " + result);
  }

  private static long oldDsnCrc(RoutingBoard board) throws Exception {
    return crc(save(board));
  }

  private static long crc(byte[] bytes) {
    CRC32 crc = new CRC32();
    crc.update(bytes);
    return crc.getValue();
  }

  private record DigestCase(String name, Consumer<RoutingBoard> mutation) {}
}
