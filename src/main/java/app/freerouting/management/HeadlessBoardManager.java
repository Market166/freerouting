package app.freerouting.management;

import static app.freerouting.util.gson.GsonProvider.GSON;

import app.freerouting.analytics.FRTelemetry;
import app.freerouting.board.facade.RoutingBoard;
import app.freerouting.board.model.items.ComponentOutline;
import app.freerouting.board.model.items.ConductionArea;
import app.freerouting.board.model.items.DrillItem;
import app.freerouting.board.model.items.Item;
import app.freerouting.board.model.items.ObstacleArea;
import app.freerouting.board.model.items.PadPlaneConnection;
import app.freerouting.board.model.items.Pin;
import app.freerouting.board.model.items.Trace;
import app.freerouting.board.model.items.Via;
import app.freerouting.board.model.structure.AngleRestriction;
import app.freerouting.board.model.structure.BoardOutline;
import app.freerouting.board.model.structure.Component;
import app.freerouting.board.model.structure.Components;
import app.freerouting.board.model.structure.Layer;
import app.freerouting.board.model.structure.LayerStructure;
import app.freerouting.board.model.structure.Unit;
import app.freerouting.board.state.BoardObservers;
import app.freerouting.board.state.Communication;
import app.freerouting.board.trace.PolylineTrace;
import app.freerouting.core.BoardFileDetails;
import app.freerouting.core.RoutingJob;
import app.freerouting.core.library.LogicalPart;
import app.freerouting.core.library.LogicalParts;
import app.freerouting.core.library.Package;
import app.freerouting.core.library.Packages;
import app.freerouting.core.library.Padstack;
import app.freerouting.core.library.Padstacks;
import app.freerouting.core.scoring.BoardStatistics;
import app.freerouting.datastructures.IdGenerator;
import app.freerouting.drc.ClearanceViolation;
import app.freerouting.geometry.planar.Area;
import app.freerouting.geometry.planar.FloatPoint;
import app.freerouting.geometry.planar.IntBox;
import app.freerouting.geometry.planar.IntPoint;
import app.freerouting.geometry.planar.IntVector;
import app.freerouting.geometry.planar.Line;
import app.freerouting.geometry.planar.Point;
import app.freerouting.geometry.planar.Polyline;
import app.freerouting.geometry.planar.PolylineShape;
import app.freerouting.geometry.planar.RationalVector;
import app.freerouting.geometry.planar.Shape;
import app.freerouting.geometry.planar.Vector;
import app.freerouting.gui.workspace.WorkspaceSettings;
import app.freerouting.gui.workspace.session.InteractiveActionThread;
import app.freerouting.io.BoardReadResult;
import app.freerouting.io.FileFormat;
import app.freerouting.io.kicad.KiCadBoardDrawings;
import app.freerouting.io.kicad.KiCadBoardZones;
import app.freerouting.io.kicad.KiCadDesignRules;
import app.freerouting.io.kicad.KiCadDesignRulesTranslator;
import app.freerouting.io.kicad.KiCadJsonReader;
import app.freerouting.io.kicad.KiCadNetlessCopper;
import app.freerouting.io.kicad.KiCadProject;
import app.freerouting.io.specctra.DsnReadOptions;
import app.freerouting.io.specctra.DsnReader;
import app.freerouting.io.specctra.SesWriter;
import app.freerouting.logger.FRLogger;
import app.freerouting.management.jobs.ThreadActionListener;
import app.freerouting.rules.BoardRules;
import app.freerouting.rules.ClearanceMatrix;
import app.freerouting.rules.CornerStyle;
import app.freerouting.rules.DefaultItemClearanceClasses;
import app.freerouting.rules.DifferentialPair;
import app.freerouting.rules.DifferentialPairDetector;
import app.freerouting.rules.DifferentialPairs;
import app.freerouting.rules.MeanderPatternType;
import app.freerouting.rules.NetClass;
import app.freerouting.rules.NetClasses;
import app.freerouting.rules.NetLengthConstraint;
import app.freerouting.rules.NetMeanderConstraint;
import app.freerouting.rules.ViaInfo;
import app.freerouting.rules.ViaInfos;
import app.freerouting.rules.ViaRule;
import app.freerouting.settings.GlobalSettings;
import app.freerouting.settings.sources.DefaultSettings;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * Manages routing board operations in headless (non-GUI) mode for automated processing.
 *
 * <p>This class provides the core board management functionality without requiring a graphical user
 * interface, making it suitable for:
 *
 * <ul>
 *   <li><strong>Batch Processing:</strong> Automated routing of multiple boards
 *   <li><strong>Command-Line Tools:</strong> Server-side or CLI-based routing operations
 *   <li><strong>Testing:</strong> Automated testing of routing algorithms
 *   <li><strong>Integration:</strong> Embedding in other applications or services
 * </ul>
 *
 * <p><strong>Key Responsibilities:</strong>
 *
 * <ul>
 *   <li><strong>Board Creation:</strong> Initialize routing boards from design files
 *   <li><strong>File I/O:</strong> Load DSN files and save SES session files
 *   <li><strong>Board State:</strong> Manage board data and detect changes via checksums
 *   <li><strong>Routing Coordination:</strong> Coordinate with routing algorithms and jobs
 *   <li><strong>Settings Management:</strong> Handle interactive settings in headless context
 * </ul>
 *
 * <p><strong>Design Pattern:</strong> This class implements the {@link BoardManager} interface,
 * providing headless-specific implementations while maintaining compatibility with the broader
 * board management architecture. It can be used as a drop-in replacement for {@link
 * app.freerouting.gui.workspace.GuiBoardManager} when GUI is not needed.
 *
 * <p><strong>Thread Safety:</strong> The {@link #replaceRoutingBoard(RoutingBoard)} method is
 * synchronized to allow thread-safe board replacement during multi-threaded routing operations.
 *
 * <p><strong>Usage Example:</strong>
 *
 * <pre>{@code
 * HeadlessBoardManager manager = new HeadlessBoardManager(routingJob);
 * BoardReadResult result = manager.loadFromSpecctraDsn(inputStream, observers, idGenerator);
 * if (result instanceof BoardReadResult.Success) {
 *     // Perform routing operations
 *     manager.saveAsSpecctraSessionSes(outputStream, "designName");
 * }
 * }</pre>
 *
 * @see BoardManager
 * @see app.freerouting.gui.workspace.GuiBoardManager
 * @see RoutingBoard
 * @see RoutingJob
 */
public class HeadlessBoardManager implements BoardManager {

  private static final String BOARD_EDGE_CLEARANCE_CLASS_NAME = "board_edge";
  private static final String HOLE_EDGE_CLEARANCE_CLASS_NAME = "hole_edge";

  /** Suffix of the hole class made for a hole keepout that already has a class of its own. */
  private static final String HOLE_CLASS_SUFFIX = "+" + HOLE_EDGE_CLEARANCE_CLASS_NAME;

  /**
   * True once {@link #applyCopperToEdgeClearanceOverride()} has assigned the {@code board_edge}
   * class to the outline of the current board. The override runs again after the pins are inserted,
   * so the default value can be capped by the real pin-to-outline gaps.
   */
  private boolean edgeClearanceAppliedByOverride;

  /**
   * Maps each derived hole clearance class index created by {@link
   * #assignHoleKeepoutClearanceClass(int)} on the current board to the source clearance class index
   * it was derived from. Cleared whenever a new board is created.
   */
  private final Map<Integer, Integer> derivedHoleClearanceSources = new LinkedHashMap<>();

  /**
   * Listener for autorouter thread events during automated routing operations.
   *
   * <p>Receives notifications about:
   *
   * <ul>
   *   <li>Routing progress updates
   *   <li>Thread completion or failure
   *   <li>Routing statistics and metrics
   * </ul>
   *
   * <p>Typically used for logging, progress reporting, or coordinating with external systems.
   *
   * @see ThreadActionListener
   * @see InteractiveActionThread
   */
  public ThreadActionListener autorouterListener;

  /**
   * The routing board containing all PCB design data and routing state.
   *
   * <p><strong>Design Issue:</strong> Board management architecture has redundancy issues:
   *
   * <ul>
   *   <li>{@link BoardManager} holds a board reference
   *   <li>{@link app.freerouting.autoroute.pipeline.NamedAlgorithm} may hold a board reference
   *   <li>{@link RoutingJob} holds a board reference
   * </ul>
   *
   * <p>These references must be kept synchronized to avoid inconsistencies. This is a known
   * architectural issue that should be addressed in future refactoring.
   *
   * @see RoutingBoard
   */
  protected RoutingBoard board;

  /**
   * The routing job context that orchestrates the routing process.
   *
   * <p>Contains:
   *
   * <ul>
   *   <li>Router settings and algorithm configuration
   *   <li>Logging and error handling
   *   <li>Global settings and feature flags
   *   <li>Analytics and metrics collection
   * </ul>
   *
   * @see RoutingJob
   */
  protected RoutingJob routingJob;

  /**
   * CRC32 checksum of the board in its original/saved state.
   *
   * <p>Used for change detection by comparing against the current board checksum. This allows:
   *
   * <ul>
   *   <li>Detecting unsaved changes before closing
   *   <li>Validating board integrity after operations
   *   <li>Determining if a save operation is needed
   * </ul>
   *
   * <p>The checksum is a structural digest of the in-memory board, updated after successful load or
   * save operations.
   *
   * @see #calculateCrc32()
   */
  protected long originalBoardChecksum;

  /**
   * Creates a new headless board manager for the specified routing job.
   *
   * <p>The manager is created in an uninitialized state with no board loaded. Call {@link
   * #loadFromSpecctraDsn} or {@link #createBoard} to initialize the board before performing routing
   * operations.
   *
   * @param routingJob the routing job context that will orchestrate routing operations
   * @see #loadFromSpecctraDsn(InputStream, BoardObservers, IdGenerator)
   * @see #createBoard
   */
  public HeadlessBoardManager(RoutingJob routingJob) {
    this.routingJob = routingJob;
  }

  /** Returns whether the opt-in counterpart comparison runs during a board load. */
  static boolean isCounterpartComparisonEnabled(GlobalSettings settings) {
    return settings != null
        && settings.featureFlags != null
        && settings.featureFlags.compareCounterpartOnLoad;
  }

  private static void compareCounterpartBoardIfPresent(RoutingBoard board, String inputFilename) {
    if (inputFilename == null) {
      return;
    }
    String counterpartPath = null;
    if (inputFilename.toLowerCase().endsWith(".dsn")) {
      counterpartPath = inputFilename.substring(0, inputFilename.length() - 4) + ".json";
    } else if (inputFilename.toLowerCase().endsWith(".json")) {
      counterpartPath = inputFilename.substring(0, inputFilename.length() - 5) + ".dsn";
    }
    if (counterpartPath == null) {
      return;
    }
    java.io.File counterpartFile = new java.io.File(counterpartPath);
    if (!counterpartFile.exists()) {
      return;
    }
    RoutingBoard counterpartBoard = loadBoardFromFileForComparison(counterpartFile);
    if (counterpartBoard == null) {
      return;
    }
    app.freerouting.board.state.BoardComparator.ComparisonResult comparison =
        app.freerouting.board.state.BoardComparator.compare(board, counterpartBoard, 1e-3);
    if (comparison.areEqual) {
      FRLogger.debug(
          "Counterpart comparison: The loaded board and its counterpart '"
              + counterpartFile.getName()
              + "' are identical in representation.");
    } else {
      FRLogger.warn(
          "Counterpart comparison: Differences detected between loaded board and counterpart '"
              + counterpartFile.getName()
              + "'.");
      FRLogger.debug(comparison.report);
    }
  }

  private static RoutingBoard loadBoardFromFileForComparison(java.io.File file) {
    try (java.io.InputStream is = new java.io.FileInputStream(file)) {
      if (file.getName().toLowerCase().endsWith(".json")) {
        try (java.io.Reader r =
            new java.io.InputStreamReader(is, java.nio.charset.StandardCharsets.UTF_8)) {
          app.freerouting.io.BoardReadResult readResult =
              app.freerouting.io.kicad.KiCadJsonReader.readBoard(r, null, null);
          if (readResult instanceof app.freerouting.io.BoardReadResult.Success success) {
            return (RoutingBoard) success.board();
          } else if (readResult
              instanceof app.freerouting.io.BoardReadResult.OutlineMissing outlineMissing) {
            return (RoutingBoard) outlineMissing.board();
          }
        }
      } else {
        app.freerouting.io.BoardReadResult readResult =
            app.freerouting.io.specctra.DsnReader.readBoard(is, null, null, file.getName());
        if (readResult instanceof app.freerouting.io.BoardReadResult.Success success) {
          return (RoutingBoard) success.board();
        } else if (readResult
            instanceof app.freerouting.io.BoardReadResult.OutlineMissing outlineMissing) {
          return (RoutingBoard) outlineMissing.board();
        }
      }
    } catch (Exception e) {
      FRLogger.error("Failed to load counterpart board: " + e.getMessage(), e);
    }
    return null;
  }

  /**
   * Returns the routing board managed by this instance.
   *
   * <p>The routing board contains all PCB design data including:
   *
   * <ul>
   *   <li>Board outline and layers
   *   <li>Components and their pads
   *   <li>Traces, vias, and routing results
   *   <li>Design rules and net definitions
   * </ul>
   *
   * @return the routing board, or null if no board has been loaded or created
   * @see RoutingBoard
   */
  @Override
  public RoutingBoard getRoutingBoard() {
    return this.board;
  }

  /**
   * Replaces the current routing board with a new instance in a thread-safe manner.
   *
   * <p>This method is synchronized to prevent race conditions when multiple threads might access or
   * modify the board reference. Typical use cases include:
   *
   * <ul>
   *   <li>Swapping boards during multi-board batch processing
   *   <li>Replacing the board after major structural changes
   *   <li>Testing scenarios requiring board substitution
   * </ul>
   *
   * <p><strong>Warning:</strong> Ensure the new board is compatible with the current routing job
   * settings to avoid inconsistencies.
   *
   * @param newRoutingBoard the new routing board to use (must not be null)
   */
  public synchronized void replaceRoutingBoard(RoutingBoard newRoutingBoard) {
    this.board = newRoutingBoard;
  }

  /**
   * Creates and initializes a new routing board with the specified parameters.
   *
   * <p>This method constructs a new {@link RoutingBoard} from scratch with:
   *
   * <ul>
   *   <li><strong>Geometry:</strong> Bounding box, layer structure, and board outline
   *   <li><strong>Rules:</strong> Design rules including clearances and net definitions
   *   <li><strong>Communication:</strong> Integration with external systems (DSN format)
   * </ul>
   *
   * <p>The outline clearance class is determined from the provided class name or defaults to the
   * area clearance class from the default net class.
   *
   * <p>After board creation, interactive settings are initialized to default values based on the
   * board configuration.
   *
   * <p><strong>Note:</strong> If a board already exists, a warning is logged but the operation
   * proceeds, replacing the existing board.
   *
   * @param boundingBox the rectangular boundary of the board
   * @param layerStructure the layer stack-up definition
   * @param outlineShapes array of shapes defining the board outline
   * @param outlineClearanceClassName name of the clearance class for the outline
   * @param rules the board design rules and constraints
   * @param boardCommunication communication interface for external integration
   * @see RoutingBoard#RoutingBoard
   * @see WorkspaceSettings
   */
  @Override
  public void createBoard(
      IntBox boundingBox,
      LayerStructure layerStructure,
      PolylineShape[] outlineShapes,
      String outlineClearanceClassName,
      BoardRules rules,
      Communication boardCommunication) {
    if (this.board != null) {
      routingJob.logWarning(" BoardHandling.create_board: board already created");
    }
    int outlineClClassNo = 0;

    if (rules != null) {
      if (outlineClearanceClassName != null && rules.clearanceMatrix != null) {
        outlineClClassNo = rules.clearanceMatrix.getNo(outlineClearanceClassName);
        outlineClClassNo = Math.max(outlineClClassNo, 0);
      } else {
        outlineClClassNo =
            rules
                .getDefaultNetClass()
                .defaultItemClearanceClasses
                .get(DefaultItemClearanceClasses.ItemClass.AREA);
      }
    }
    this.board =
        new RoutingBoard(
            boundingBox,
            layerStructure,
            outlineShapes,
            outlineClClassNo,
            rules,
            boardCommunication);
    this.edgeClearanceAppliedByOverride = false;
    this.derivedHoleClearanceSources.clear();
    applyCopperToEdgeClearanceOverride();
    applyHoleClearanceOverride();
    applyHoleToHole();
    applyExactCopperOverride();
    applyViaInPadAutoDetection();
    applyPlaneNetsOverride();
    applyPlaneAsObstacleOverride();
    applyClearanceToleranceOverride();
    applyMeanderSettingsOverride();
  }

  private void applyHoleToHole() {
    if (this.board == null
        || this.board.rules == null
        || this.routingJob == null
        || this.routingJob.routerSettings == null
        || this.routingJob.routerSettings.holeToHoleUm == null) {
      return;
    }
    double um = this.routingJob.routerSettings.holeToHoleUm;
    if (um < 0 || !Double.isFinite(um)) {
      FRLogger.warn("Ignoring router.hole_to_hole_um because it is negative: " + um);
      return;
    }
    this.board.rules.setMinHoleToHole(
        (int) Math.floor(this.board.communication.physicalToBoard(um, Unit.UM) + 0.5));
  }

  private void applyExactCopperOverride() {
    if (this.board == null
        || this.board.rules == null
        || this.routingJob == null
        || this.routingJob.routerSettings == null
        || this.routingJob.routerSettings.exactCopper == null) {
      return;
    }
    this.board.rules.setExactCopper(this.routingJob.routerSettings.exactCopper);
  }

  private void applyViaInPadAutoDetection() {
    if (this.board == null || this.routingJob == null || this.routingJob.routerSettings == null) {
      return;
    }
    if (this.routingJob.routerSettings.autorouter == null) {
      this.routingJob.routerSettings.autorouter = new app.freerouting.settings.AutorouterSettings();
    }
    Boolean viaInPad = this.routingJob.routerSettings.autorouter.viaInPad;
    Boolean viaTouchingPad = this.routingJob.routerSettings.autorouter.viaTouchingPad;
    if (viaInPad == null || viaTouchingPad == null) {
      boolean inPadDetected = false;
      boolean touchingDetected = false;
      for (app.freerouting.board.model.items.Via via : this.board.getVias()) {
        if (!inPadDetected
            && app.freerouting.board.actions.ForcedViaInserter.holeInSmdPad(
                this.board, via.getPadstack(), via.getCenter(), via.netNumbers)) {
          inPadDetected = true;
          touchingDetected = true;
          break;
        }
        if (!touchingDetected
            && app.freerouting.board.actions.ForcedViaInserter.crowdsOwnPad(
                this.board,
                via.getPadstack(),
                via.clearanceClassIndex(),
                via.getCenter(),
                via.netNumbers != null && via.netNumbers.length > 0 ? via.netNumbers[0] : 0)) {
          touchingDetected = true;
        }
      }
      if (viaInPad == null) {
        if (inPadDetected && !Boolean.FALSE.equals(viaTouchingPad)) {
          this.routingJob.routerSettings.autorouter.viaInPad = true;
          if (viaTouchingPad == null) {
            this.routingJob.routerSettings.autorouter.viaTouchingPad = true;
          }
          FRLogger.info("The board's own vias decide: router.autorouter.via_in_pad = true.");
        } else if (touchingDetected && viaTouchingPad == null) {
          this.routingJob.routerSettings.autorouter.viaInPad = false;
          this.routingJob.routerSettings.autorouter.viaTouchingPad = true;
          FRLogger.info("The board's own vias decide: router.autorouter.via_touching_pad = true.");
        } else {
          this.routingJob.routerSettings.autorouter.viaInPad = false;
        }
      }
      if (this.routingJob.routerSettings.autorouter.viaTouchingPad == null) {
        this.routingJob.routerSettings.autorouter.viaTouchingPad = touchingDetected;
      }
    }
    this.board.rules.setViaInPad(
        Boolean.TRUE.equals(this.routingJob.routerSettings.autorouter.viaInPad),
        Boolean.TRUE.equals(this.routingJob.routerSettings.autorouter.viaTouchingPad));
  }

  /**
   * Translates the KiCad custom design rules of the job into clearance classes. Runs before the
   * other clearance overrides, so that they also reach the classes it adds, and after the net class
   * exclusions, which the split net classes inherit.
   */
  private void applyKiCadDesignRules() {
    KiCadDesignRules designRules = this.routingJob.kicadDesignRules;
    if (designRules == null || this.board == null) {
      return;
    }
    KiCadDesignRulesTranslator.Result result =
        KiCadDesignRulesTranslator.apply(this.board, designRules);
    for (String warning : result.warnings()) {
      this.routingJob.logWarning("KiCad design rules: " + warning);
    }
    this.routingJob.logInfo(KiCadDesignRulesTranslator.summary(result, designRules.sourceName()));
  }

  /**
   * Makes the larger of the minimum track width and the minimum connection width of the KiCad
   * project of the job, both checked on traces by the KiCad DRC, the narrowest trace the board
   * allows. The neck width taken from the project is only a router setting, which the fallback
   * strategies relax (no-neck, continue-no-neck, continue-fine-neck, neck-100um); every automatic
   * narrowing also stops at the narrowest allowed trace, so none of them goes below the width the
   * KiCad DRC checks.
   */
  private void applyKiCadProjectMinTrackWidth() {
    KiCadProject project = this.routingJob.kicadProject;
    if (project == null || project.narrowestTraceWidthUm() == null || this.board == null) {
      return;
    }
    double minWidth =
        this.board.communication.physicalToBoard(project.narrowestTraceWidthUm(), Unit.UM);
    int minHalfWidth = (int) Math.ceil(minWidth / 2);
    if (minHalfWidth > this.board.rules.getMinAllowedTraceHalfWidth()) {
      this.board.rules.setMinAllowedTraceHalfWidth(minHalfWidth);
      this.routingJob.logInfo(
          "KiCad project: no automatic narrowing below the minimum track or connection width of "
              + project.narrowestTraceWidthUm()
              + " um.");
    }
  }

  /**
   * Gives each plane the clearance and the minimum width of its zone in the KiCad board of the job.
   * A plane is matched to the zone of its net and layer; if the net has several zones on the layer,
   * to the one whose outline has the nearest bounding box.
   */
  private void applyKiCadZoneFillRules() {
    KiCadBoardZones boardZones = this.routingJob.kicadBoardZones;
    if (boardZones == null || this.board == null) {
      return;
    }
    Communication communication = this.board.communication;
    int matched = 0;
    // board order, so that the log is the same on every run
    List<ConductionArea> areas = new ArrayList<>(this.board.getConductionAreas());
    areas.sort(Comparator.comparingInt(Item::getId));
    for (ConductionArea area : areas) {
      if (area.netCount() != 1 || this.board.rules.nets.get(area.getNetNumber(0)) == null) {
        continue;
      }
      String netName = this.board.rules.nets.get(area.getNetNumber(0)).name;
      String layerName = this.board.layerStructure.layers[area.getLayer()].name;
      // the bounding box of the plane in micrometres, as KiCad writes it into the DSN
      double[] box = communication.coordinateTransform.boardToDsn(area.boundingBox());
      for (int i = 0; i < box.length; i++) {
        box[i] = Unit.scale(box[i], communication.unit, Unit.UM);
      }
      KiCadBoardZones.Zone best = null;
      double bestDistance = Double.MAX_VALUE;
      for (KiCadBoardZones.Zone zone : boardZones.zones()) {
        if (!zone.netName().equals(netName) || !zone.isOnLayer(layerName)) {
          continue;
        }
        // the y axis of KiCad points down, the one of the DSN up
        double distance =
            Math.abs(zone.minXUm() - box[0])
                + Math.abs(-zone.maxYUm() - box[1])
                + Math.abs(zone.maxXUm() - box[2])
                + Math.abs(-zone.minYUm() - box[3]);
        if (distance < bestDistance) {
          bestDistance = distance;
          best = zone;
        }
      }
      if (best == null) {
        continue;
      }
      matched++;
      int clearance = (int) Math.ceil(communication.physicalToBoard(best.clearanceUm(), Unit.UM));
      int minWidth = (int) Math.ceil(communication.physicalToBoard(best.minThicknessUm(), Unit.UM));
      if (clearance != area.getFillClearance() || minWidth != area.getFillMinWidth()) {
        area.setFillRules(clearance, minWidth);
      }
      PadPlaneConnection.Mode padConnection =
          PadPlaneConnection.Mode.valueOf(best.padConnection().name());
      int thermalGap =
          (int) Math.round(communication.physicalToBoard(best.thermalGapUm(), Unit.UM));
      int spokeWidth =
          (int) Math.round(communication.physicalToBoard(best.thermalBridgeWidthUm(), Unit.UM));
      if (padConnection != area.getPadConnection()
          || thermalGap != area.getThermalGap()
          || spokeWidth != area.getThermalSpokeWidth()) {
        area.setPadConnectionRules(padConnection, thermalGap, spokeWidth);
      }
      double edgeClearanceUm =
          this.routingJob.kicadProject != null
              ? this.routingJob.kicadProject.copperEdgeClearanceUm()
              : boardZones.edgeClearanceUm();
      int edgeClearance = (int) Math.round(communication.physicalToBoard(edgeClearanceUm, Unit.UM));
      if (edgeClearance != area.getFillEdgeClearance()) {
        area.setFillEdgeClearance(edgeClearance);
      }
      boolean fillets = best.cornerSmoothing() == KiCadBoardZones.CornerSmoothing.FILLET;
      int corner =
          best.cornerSmoothing() == KiCadBoardZones.CornerSmoothing.NONE
              ? 0
              : (int) Math.round(communication.physicalToBoard(best.cornerRadiusUm(), Unit.UM));
      if (fillets != area.hasCornerFillets() || corner != area.getCornerSmoothing()) {
        area.setFillCornerSmoothing(fillets, corner);
      }
    }
    int matchedPads = applyKiCadPadConnections(boardZones);
    this.routingJob.logInfo(
        "KiCad board '"
            + boardZones.sourceName()
            + "': zone clearance and minimum width applied to "
            + matched
            + " of "
            + areas.size()
            + " planes, pad connection to "
            + matchedPads
            + " pads.");
  }

  /**
   * Inserts the copper drawings and texts without net of the KiCad board as obstacles: the Specctra
   * export of KiCad leaves them out of the design.
   */
  private void applyKiCadNetlessCopper() {
    KiCadBoardDrawings drawings = this.routingJob.kicadBoardDrawings;
    if (drawings == null || this.board == null || drawings.netlessCopper().isEmpty()) {
      return;
    }
    KiCadNetlessCopper.Result result = KiCadNetlessCopper.insert(this.board, drawings);
    this.routingJob.logInfo(
        "KiCad board '"
            + drawings.sourceName()
            + "': "
            + result.drawings()
            + " copper drawings and text characters without net inserted as "
            + result.areas()
            + " obstacles ("
            + result.connected()
            + " of them touching a pin, a trace or a via, an obstacle for the other nets only"
            + (result.skipped() > 0
                ? "; " + result.skipped() + " on a layer absent from the design"
                : "")
            + ").");
  }

  /**
   * Gives each pin the zone connection of its pad in the KiCad board: the pad at the position of
   * the pin, on a layer of the pin. Returns the number of pins that found their pad.
   */
  private int applyKiCadPadConnections(KiCadBoardZones boardZones) {
    Communication communication = this.board.communication;
    // the pads by cells of 10 um, to find the pad of a pin without comparing each with each
    double cell = 10.0;
    Map<Long, List<KiCadBoardZones.Pad>> padsByCell = new HashMap<>();
    for (KiCadBoardZones.Pad pad : boardZones.pads()) {
      long key = cellKey(Math.round(pad.xUm() / cell), Math.round(-pad.yUm() / cell));
      padsByCell.computeIfAbsent(key, k -> new ArrayList<>()).add(pad);
    }
    int matched = 0;
    List<Pin> pins = new ArrayList<>(this.board.getPins());
    pins.sort(Comparator.comparingInt(Item::getId));
    for (Pin pin : pins) {
      // the centre of the pin in micrometres, the y axis pointing up as in the DSN
      double[] centre = communication.coordinateTransform.boardToDsn(pin.getCenter().toFloat());
      double x = Unit.scale(centre[0], communication.unit, Unit.UM);
      double y = Unit.scale(centre[1], communication.unit, Unit.UM);
      String firstLayer = this.board.layerStructure.layers[pin.firstLayer()].name;
      String lastLayer = this.board.layerStructure.layers[pin.lastLayer()].name;
      KiCadBoardZones.Pad best = null;
      double bestDistance = 5.0;
      long cellX = Math.round(x / cell);
      long cellY = Math.round(y / cell);
      for (long dx = -1; dx <= 1; dx++) {
        for (long dy = -1; dy <= 1; dy++) {
          List<KiCadBoardZones.Pad> candidates = padsByCell.get(cellKey(cellX + dx, cellY + dy));
          if (candidates == null) {
            continue;
          }
          for (KiCadBoardZones.Pad pad : candidates) {
            double distance = Math.hypot(pad.xUm() - x, -pad.yUm() - y);
            if (distance < bestDistance
                && (pad.isOnLayer(firstLayer) || pad.isOnLayer(lastLayer))) {
              bestDistance = distance;
              best = pad;
            }
          }
        }
      }
      if (best == null) {
        continue;
      }
      matched++;
      FloatPoint shapeCentre =
          communication.coordinateTransform.dsnToBoard(
              new double[] {
                Unit.scale(best.shapeXUm(), Unit.UM, communication.unit),
                Unit.scale(-best.shapeYUm(), Unit.UM, communication.unit)
              });
      pin.setPlaneConnection(
          new PadPlaneConnection(
              PadPlaneConnection.Mode.valueOf(best.connection().name()),
              best.throughHole(),
              shapeCentre.x,
              shapeCentre.y,
              communication.physicalToBoard(best.sizeXUm() / 2.0, Unit.UM),
              communication.physicalToBoard(best.sizeYUm() / 2.0, Unit.UM),
              best.angleDeg(),
              best.spokeAngleDeg(),
              best.circular(),
              (int) Math.round(communication.physicalToBoard(best.thermalGapUm(), Unit.UM)),
              (int)
                  Math.round(communication.physicalToBoard(best.thermalBridgeWidthUm(), Unit.UM))));
    }
    return matched;
  }

  private static long cellKey(long x, long y) {
    return x * 4_000_037L + y;
  }

  private void applyHoleClearanceOverride() {
    if (this.board == null
        || this.routingJob == null
        || this.routingJob.routerSettings == null
        || this.routingJob.routerSettings.holeClearanceUm == null) {
      return;
    }

    double configuredClearanceUm = this.routingJob.routerSettings.holeClearanceUm;
    if (configuredClearanceUm < 0) {
      FRLogger.warn(
          "Ignoring router.hole_clearance_um because it is negative: " + configuredClearanceUm);
      return;
    }
    if (this.board.rules == null) {
      FRLogger.warn("Ignoring router.hole_clearance_um because board rules are unavailable.");
      return;
    }

    int configuredClearanceBoardUnits =
        (int) Math.round(this.board.communication.physicalToBoard(configuredClearanceUm, Unit.UM));
    boolean changed = configuredClearanceBoardUnits != this.board.rules.getHoleClearance();
    this.board.rules.setHoleClearance(configuredClearanceBoardUnits);
    int holeKeepouts = 0;
    if (configuredClearanceBoardUnits > 0) {
      holeKeepouts = assignHoleKeepoutClearanceClass(configuredClearanceBoardUnits);
    }
    if (changed || holeKeepouts > 0) {
      // Tree shapes are precalculated at insert time; items loaded before the override
      // (all of them, on a DSN load) must be re-inserted so their obstacle shapes include
      // the drill-hole inflation. Otherwise DRC (default tree) under-reports and routing
      // trees created later disagree with it.
      this.board.searchTreeManager.reinsertTreeItems();
    }

    if (configuredClearanceBoardUnits > 0) {
      FRLogger.info(
          "Applied drill-hole clearance override: "
              + configuredClearanceUm
              + " um ("
              + configuredClearanceBoardUnits
              + " board units)"
              + (holeKeepouts > 0 ? ", " + holeKeepouts + " hole keepouts reclassified." : "."));
    }
  }

  /**
   * KiCad's DSN export represents non-plated holes as circular per-copper-layer package keepouts,
   * which by default only get the generic AREA copper clearance. Assign those circle keepouts to a
   * dedicated "hole_edge" clearance class so other-net copper keeps hole clearance (not just copper
   * clearance) from the hole boundary. Returns the number of keepouts reclassified.
   */
  private int assignHoleKeepoutClearanceClass(int holeClearanceBoardUnits) {
    var matrix = this.board.rules.clearanceMatrix;
    if (matrix == null) {
      return 0;
    }
    java.util.List<app.freerouting.board.model.items.ObstacleArea> holeKeepouts =
        new java.util.ArrayList<>();
    for (app.freerouting.board.model.items.Item item : this.board.getItems()) {
      if (item.getClass() != app.freerouting.board.model.items.ObstacleArea.class) {
        continue;
      }
      app.freerouting.board.model.items.ObstacleArea keepout =
          (app.freerouting.board.model.items.ObstacleArea) item;
      // Package keepouts belong to a component; a circular one is a drilled hole in the
      // footprint (the only way KiCad expresses NPTH in DSN).
      if (keepout.getComponentId() > 0
          && keepout.getArea() instanceof app.freerouting.geometry.planar.Circle) {
        holeKeepouts.add(keepout);
      }
    }
    if (holeKeepouts.isEmpty()) {
      return 0;
    }
    int holeEdgeClassNo = matrix.getNo(HOLE_EDGE_CLEARANCE_CLASS_NAME);
    if (holeEdgeClassNo < 0) {
      matrix.appendClass(HOLE_EDGE_CLEARANCE_CLASS_NAME);
      holeEdgeClassNo = matrix.getNo(HOLE_EDGE_CLEARANCE_CLASS_NAME);
    }
    if (holeEdgeClassNo < 0) {
      FRLogger.warn(
          "Unable to create/find the hole_edge clearance class for the hole clearance override.");
      return 0;
    }
    int defaultAreaClassNo =
        this.board
            .rules
            .getDefaultNetClass()
            .defaultItemClearanceClasses
            .get(DefaultItemClearanceClasses.ItemClass.AREA);
    // A keepout that has a class of its own keeps it, with the hole clearance as a floor: the
    // translation of a .kicad_dru gives the pads without net that KiCad exports as keepouts the
    // clearances of their rules, and this runs again after it. Each hole class is built from a
    // source class: hole_edge from the generic AREA class, a "<class>+hole_edge" from <class>.
    Map<Integer, Integer> sourceOfHoleClass = new LinkedHashMap<>();
    sourceOfHoleClass.put(holeEdgeClassNo, defaultAreaClassNo);
    Map<app.freerouting.board.model.items.ObstacleArea, Integer> targetOfKeepout =
        new LinkedHashMap<>();
    for (app.freerouting.board.model.items.ObstacleArea keepout : holeKeepouts) {
      int current = keepout.clearanceClassIndex();
      int target;
      if (current == holeEdgeClassNo || current <= 0 || current == defaultAreaClassNo) {
        target = holeEdgeClassNo;
      } else if (derivedHoleClearanceSources.containsKey(current)) {
        target = current;
        sourceOfHoleClass.putIfAbsent(current, derivedHoleClearanceSources.get(current));
      } else {
        Integer existingDerived = findDerivedHoleClassForSource(current);
        if (existingDerived != null) {
          target = existingDerived;
          sourceOfHoleClass.putIfAbsent(target, current);
        } else {
          String currentName = matrix.getName(current);
          if (currentName == null) {
            target = holeEdgeClassNo;
          } else {
            String baseName = currentName + HOLE_CLASS_SUFFIX;
            String name = baseName;
            int disambiguator = 2;
            while (matrix.getNo(name) >= 0) {
              name = baseName + "_" + disambiguator++;
            }
            matrix.appendClass(name);
            target = matrix.getNo(name);
            if (target < 0) {
              FRLogger.warn(
                  "Unable to create the " + name + " clearance class: keepout left as is.");
              continue;
            }
            derivedHoleClearanceSources.put(target, current);
            sourceOfHoleClass.putIfAbsent(target, current);
          }
        }
      }
      targetOfKeepout.put(keepout, target);
    }
    for (Map.Entry<Integer, Integer> holeClass : sourceOfHoleClass.entrySet()) {
      int classNo = holeClass.getKey();
      int source = holeClass.getValue();
      for (int layer = 0; layer < matrix.getLayerCount(); layer++) {
        for (int other = 1; other < matrix.getClassCount(); other++) {
          // Never reduce an existing requirement: hole clearance is a floor on top of the
          // clearance the keepout would otherwise get. Between two hole classes, from both sources.
          int otherSource = sourceOfHoleClass.getOrDefault(other, other);
          int value =
              Math.max(holeClearanceBoardUnits, matrix.getValue(source, otherSource, layer, false));
          matrix.setValue(classNo, other, layer, value);
          matrix.setValue(other, classNo, layer, value);
        }
      }
    }
    int reclassified = 0;
    for (Map.Entry<app.freerouting.board.model.items.ObstacleArea, Integer> entry :
        targetOfKeepout.entrySet()) {
      app.freerouting.board.model.items.ObstacleArea keepout = entry.getKey();
      if (keepout.clearanceClassIndex() != entry.getValue()) {
        keepout.setClearanceClassIndex(entry.getValue());
        keepout.clearDerivedData();
        reclassified++;
      }
    }
    return reclassified;
  }

  private Integer findDerivedHoleClassForSource(int sourceClassNo) {
    for (Map.Entry<Integer, Integer> entry : derivedHoleClearanceSources.entrySet()) {
      if (entry.getValue() == sourceClassNo) {
        return entry.getKey();
      }
    }
    return null;
  }

  private void applyCopperToEdgeClearanceOverride() {
    if (this.board == null
        || this.routingJob == null
        || this.routingJob.routerSettings == null
        || this.routingJob.routerSettings.copperToEdgeClearanceUm == null) {
      return;
    }

    double configuredClearanceUm = this.routingJob.routerSettings.copperToEdgeClearanceUm;
    if (configuredClearanceUm < 0) {
      FRLogger.warn(
          "Ignoring router.copper_to_edge_clearance_um because it is negative: "
              + configuredClearanceUm);
      return;
    }
    if (this.board.rules == null || this.board.rules.clearanceMatrix == null) {
      FRLogger.warn(
          "Ignoring router.copper_to_edge_clearance_um because board rules are unavailable.");
      return;
    }

    var outline = this.board.getOutline();
    if (outline == null) {
      FRLogger.warn(
          "Ignoring router.copper_to_edge_clearance_um because the board outline is unavailable.");
      return;
    }

    int defaultAreaClassNo =
        this.board
            .rules
            .getDefaultNetClass()
            .defaultItemClearanceClasses
            .get(DefaultItemClearanceClasses.ItemClass.AREA);
    boolean usesFallbackOutlineClass = outline.clearanceClassIndex() == defaultAreaClassNo;
    boolean usesDefaultEdgeClearanceValue =
        Math.abs(configuredClearanceUm - DefaultSettings.DEFAULT_COPPER_TO_EDGE_CLEARANCE_UM)
            < 1e-9;
    // Keep explicit DSN outline-clearance classes untouched when only the global default is active.
    if (usesDefaultEdgeClearanceValue
        && !usesFallbackOutlineClass
        && !edgeClearanceAppliedByOverride) {
      return;
    }

    int configuredClearanceBoardUnits =
        (int) Math.round(this.board.communication.physicalToBoard(configuredClearanceUm, Unit.UM));

    if (usesDefaultEdgeClearanceValue) {
      // The default value is only a guess. Never demand more edge clearance than the input already
      // has: a pin that is closer to the outline than the default would block every connection.
      double maximumPinClearance = outline.maximumPinClearance();
      if (maximumPinClearance < configuredClearanceBoardUnits) {
        int cappedClearanceBoardUnits = (int) Math.max(0, Math.floor(maximumPinClearance));
        FRLogger.debug(
            "Copper-to-edge clearance capped from "
                + configuredClearanceBoardUnits
                + " to "
                + cappedClearanceBoardUnits
                + " board units because a pin is closer to the board outline.");
        configuredClearanceBoardUnits = cappedClearanceBoardUnits;
      }
    }

    var matrix = this.board.rules.clearanceMatrix;
    int boardEdgeClassNo = matrix.getNo(BOARD_EDGE_CLEARANCE_CLASS_NAME);
    if (boardEdgeClassNo < 0) {
      matrix.appendClass(BOARD_EDGE_CLEARANCE_CLASS_NAME);
      boardEdgeClassNo = matrix.getNo(BOARD_EDGE_CLEARANCE_CLASS_NAME);
    }
    if (boardEdgeClassNo < 0) {
      FRLogger.warn(
          "Unable to create/find the board_edge clearance class for copper-to-edge override.");
      return;
    }

    for (int layer = 0; layer < matrix.getLayerCount(); layer++) {
      for (int classNo = 1; classNo < matrix.getClassCount(); classNo++) {
        matrix.setValue(boardEdgeClassNo, classNo, layer, configuredClearanceBoardUnits);
        matrix.setValue(classNo, boardEdgeClassNo, layer, configuredClearanceBoardUnits);
      }
    }

    if (this.board.searchTreeManager != null) {
      this.board.searchTreeManager.remove(outline);
    }
    outline.setClearanceClassIndex(boardEdgeClassNo);
    edgeClearanceAppliedByOverride = true;
    outline.clearDerivedData();
    if (this.board.searchTreeManager != null) {
      this.board.searchTreeManager.insert(outline);
    }
    outline.updateSlicesToTraceWidths();

    FRLogger.debug(
        "Applied copper-to-edge clearance override: "
            + configuredClearanceUm
            + " um ("
            + configuredClearanceBoardUnits
            + " board units).");
  }

  private void applyPlaneNetsOverride() {
    if (this.board == null
        || this.board.rules == null
        || this.board.rules.nets == null
        || this.routingJob == null
        || this.routingJob.routerSettings == null
        || this.routingJob.routerSettings.planeNets == null) {
      return;
    }

    for (String netName : this.routingJob.routerSettings.planeNets) {
      if (netName == null || netName.isBlank()) {
        continue;
      }
      java.util.Collection<app.freerouting.rules.Net> matchingNets =
          this.board.rules.nets.get(netName.trim());
      for (app.freerouting.rules.Net net : matchingNets) {
        if (!net.containsPlane()) {
          net.setContainsPlane(true);
          FRLogger.info(
              "Configured net '" + net.name + "' as a power plane net via router.plane_nets.");
        }
      }
    }
  }

  private void applyPlaneAsObstacleOverride() {
    if (this.board == null
        || this.routingJob == null
        || this.routingJob.routerSettings == null
        || this.routingJob.routerSettings.planeAsObstacle == null) {
      return;
    }

    boolean asObstacle = this.routingJob.routerSettings.planeAsObstacle;
    this.board.changePlaneAsObstacle(asObstacle);
    FRLogger.debug("Applied plane_as_obstacle override: " + asObstacle);
  }

  private void applyClearanceToleranceOverride() {
    if (this.board == null
        || this.board.rules == null
        || this.routingJob == null
        || this.routingJob.routerSettings == null
        || this.routingJob.routerSettings.clearanceToleranceUm == null) {
      return;
    }

    double toleranceUm = this.routingJob.routerSettings.clearanceToleranceUm;
    if (!Double.isFinite(toleranceUm) || toleranceUm < 0) {
      FRLogger.warn(
          "Ignoring router.clearance_tolerance_um because it is invalid (must be finite and >= 0): "
              + toleranceUm);
      return;
    }

    this.board.rules.clearanceToleranceUm = toleranceUm;
    if (this.routingJob.drcSettings != null) {
      this.routingJob.drcSettings.clearanceToleranceUm = toleranceUm;
    }
    FRLogger.debug("Applied clearance tolerance: " + toleranceUm + " um.");
  }

  private void applyMeanderSettingsOverride() {
    if (this.board == null
        || this.board.rules == null
        || this.board.communication == null
        || this.routingJob == null
        || this.routingJob.routerSettings == null) {
      return;
    }

    int boardResolution = Math.max(1, this.board.communication.resolution);
    double mmToBoardScale = Unit.scale(boardResolution, Unit.MM, this.board.communication.unit);

    // Ensure default meander constraints are properly scaled to board units
    this.board.rules.initDefaultMeanderConstraints(mmToBoardScale);

    var settings = this.routingJob.routerSettings;
    if (settings.meanderMinAmplitudeMm == null
        && settings.meanderMaxAmplitudeMm == null
        && settings.meanderSpacingMm == null
        && settings.meanderCornerStyle == null
        && settings.meanderRadiusPercentage == null
        && settings.meanderSingleSided == null) {
      return;
    }

    boolean usesDefaultValues =
        (settings.meanderMinAmplitudeMm == null
                || Math.abs(
                        settings.meanderMinAmplitudeMm
                            - DefaultSettings.DEFAULT_MEANDER_MIN_AMPLITUDE_MM)
                    < 1e-9)
            && (settings.meanderMaxAmplitudeMm == null
                || Math.abs(
                        settings.meanderMaxAmplitudeMm
                            - DefaultSettings.DEFAULT_MEANDER_MAX_AMPLITUDE_MM)
                    < 1e-9)
            && (settings.meanderSpacingMm == null
                || Math.abs(settings.meanderSpacingMm - DefaultSettings.DEFAULT_MEANDER_SPACING_MM)
                    < 1e-9)
            && (settings.meanderCornerStyle == null
                || DefaultSettings.DEFAULT_MEANDER_CORNER_STYLE.equalsIgnoreCase(
                    settings.meanderCornerStyle))
            && (settings.meanderRadiusPercentage == null
                || Math.abs(
                        settings.meanderRadiusPercentage
                            - DefaultSettings.DEFAULT_MEANDER_RADIUS_PERCENTAGE)
                    < 1e-9)
            && (settings.meanderSingleSided == null
                || settings.meanderSingleSided == DefaultSettings.DEFAULT_MEANDER_SINGLE_SIDED);

    // Keep explicit DSN meander rules untouched when only the global default settings are active.
    if (usesDefaultValues) {
      return;
    }

    double minAmpMm =
        settings.meanderMinAmplitudeMm != null
            ? settings.meanderMinAmplitudeMm
            : DefaultSettings.DEFAULT_MEANDER_MIN_AMPLITUDE_MM;
    double maxAmpMm =
        settings.meanderMaxAmplitudeMm != null
            ? settings.meanderMaxAmplitudeMm
            : DefaultSettings.DEFAULT_MEANDER_MAX_AMPLITUDE_MM;
    double spacingMm =
        settings.meanderSpacingMm != null
            ? settings.meanderSpacingMm
            : DefaultSettings.DEFAULT_MEANDER_SPACING_MM;
    CornerStyle cornerStyle =
        settings.meanderCornerStyle != null
            ? CornerStyle.parse(settings.meanderCornerStyle)
            : CornerStyle.valueOf(DefaultSettings.DEFAULT_MEANDER_CORNER_STYLE);
    double radiusPct =
        settings.meanderRadiusPercentage != null
            ? settings.meanderRadiusPercentage
            : DefaultSettings.DEFAULT_MEANDER_RADIUS_PERCENTAGE;
    boolean singleSided =
        settings.meanderSingleSided != null
            ? settings.meanderSingleSided
            : DefaultSettings.DEFAULT_MEANDER_SINGLE_SIDED;

    for (MeanderPatternType type : MeanderPatternType.values()) {
      double defaultTypeSpacingMm =
          switch (type) {
            case DIFF_PAIR -> NetMeanderConstraint.DEFAULT_SPACING_DIFF_PAIR_MM;
            case DIFF_PAIR_SKEW -> NetMeanderConstraint.DEFAULT_SPACING_DIFF_PAIR_SKEW_MM;
            case SINGLE_TRACK -> NetMeanderConstraint.DEFAULT_SPACING_SINGLE_TRACK_MM;
          };
      double typeSpacingMm =
          (settings.meanderSpacingMm != null) ? settings.meanderSpacingMm : defaultTypeSpacingMm;

      NetMeanderConstraint constraint =
          NetMeanderConstraint.ofMm(
              minAmpMm,
              maxAmpMm,
              typeSpacingMm,
              cornerStyle,
              radiusPct,
              singleSided,
              mmToBoardScale);

      this.board.rules.setDefaultMeanderConstraint(type, constraint);
      FRLogger.debug(
          "Applied meander pattern settings to board rules default constraint for "
              + type
              + ": "
              + constraint);
    }
  }

  /**
   * Returns the current routing job context associated with this board manager.
   *
   * <p>The routing job orchestrates the routing process and provides:
   *
   * <ul>
   *   <li>Router algorithm settings and configuration
   *   <li>Logging and error handling facilities
   *   <li>Global settings and feature flags
   *   <li>Analytics and metrics collection
   * </ul>
   *
   * @return the current routing job, or null if no job is set
   * @see RoutingJob
   */
  @Override
  public RoutingJob getCurrentRoutingJob() {
    return this.routingJob;
  }

  /**
   * Calculates a CRC32 checksum of the current board state.
   *
   * <p>The checksum is a deterministic structural digest of the in-memory board: layer names and
   * types, board rules (clearance matrix, net/via classes, trace widths, via definitions), padstack
   * and package geometry, components, the net table, and every board item (identity, type, layers,
   * nets, fixed state, clearance class, and geometry) in id order. It replaces the old
   * implementation, which serialised the whole board to DSN just to hash the bytes; that cost about
   * 260 ms on a 7,000-item board and accounted for a fifth of its load time.
   *
   * <p><strong>Use Cases:</strong>
   *
   * <ul>
   *   <li><strong>Change Detection:</strong> Compare against {@link #originalBoardChecksum} to
   *       detect if the board has been modified
   *   <li><strong>Integrity Verification:</strong> Ensure board data hasn't been corrupted
   *   <li><strong>Version Control:</strong> Track board modifications over time
   * </ul>
   *
   * <p>All call sites use this value for change detection between two states of the same in-memory
   * board, never as a byte-for-byte hash of a file on disk. File hashes continue to use {@link
   * BoardFileDetails#calculateCrc32(InputStream)}.
   *
   * @return the CRC32 checksum value of the board's structural representation
   * @see #originalBoardChecksum
   * @see BoardFileDetails#calculateCrc32(InputStream)
   */
  public long calculateCrc32() {
    return calculateCrc32ForBoard(this.getRoutingBoard());
  }

  private long calculateCrc32ForBoard(RoutingBoard board) {
    return calculateStructuralChecksum(board);
  }

  /**
   * Computes the structural digest used by {@link #calculateCrc32()}.
   *
   * <p>Items are sorted by id before hashing, so the result does not depend on the iteration order
   * of the board's item list. Nets are visited by net number. The digest folds the persisted board
   * state: rules, layer names/types, padstack/package geometry, components, item identifiers,
   * coordinates, fixed state, clearance class, and net assignments. Moving or editing a trace, via,
   * or pad, or changing a rule, layer, or net class changes it, while two loads of the same file
   * produce the same value.
   */
  static long calculateStructuralChecksum(RoutingBoard board) {
    CRC32 crc = new CRC32();
    if (board == null) {
      return crc.getValue();
    }

    updateInt(crc, board.getLayerCount());
    updateLayers(crc, board.layerStructure);
    updateCommunication(crc, board.communication);
    updateRules(crc, board.rules, board.getLayerCount());
    updatePadstacks(crc, board.library == null ? null : board.library.padstacks);
    updatePackages(crc, board.library == null ? null : board.library.packages);
    updateLogicalParts(crc, board.library == null ? null : board.library.logicalParts);
    updateComponents(crc, board.components);

    var nets = board.rules.nets;
    int netCount = nets.maxNetNumber();
    updateInt(crc, netCount);
    for (int netNumber = 1; netNumber <= netCount; netNumber++) {
      var net = nets.get(netNumber);
      if (net == null) {
        updateInt(crc, -1);
        continue;
      }
      updateInt(crc, net.netNumber);
      updateInt(crc, net.subnetNumber);
      updateString(crc, net.name);
      updateInt(crc, net.containsPlane() ? 1 : 0);
      updateInt(crc, net.isIgnoredByAutorouter() ? 1 : 0);
      updateInt(crc, net.isRoutedFirst() ? 1 : 0);
      NetClass netClass = net.getNetClass();
      updateString(crc, netClass == null ? null : netClass.getName());
      updateInt(crc, net.hasExplicitLengthConstraint() ? 1 : 0);
      NetLengthConstraint lengthConstraint = net.getExplicitLengthConstraint();
      if (lengthConstraint != null) {
        updateDouble(crc, lengthConstraint.minLength());
        updateDouble(crc, lengthConstraint.maxLength());
      }
      updateInt(crc, net.hasExplicitMeanderConstraint() ? 1 : 0);
      NetMeanderConstraint meanderConstraint = net.getExplicitMeanderConstraint();
      if (meanderConstraint != null) {
        updateString(crc, meanderConstraint.toString());
      }
    }

    List<Item> items = new ArrayList<>(board.getItems());
    items.sort(Comparator.comparingInt(Item::getId));
    updateInt(crc, items.size());
    for (Item item : items) {
      updateItem(crc, item);
    }
    return crc.getValue();
  }

  private static void updateLayers(CRC32 crc, LayerStructure layerStructure) {
    if (layerStructure == null || layerStructure.layers == null) {
      updateInt(crc, 0);
      return;
    }
    updateInt(crc, layerStructure.layers.length);
    for (Layer layer : layerStructure.layers) {
      if (layer == null) {
        updateInt(crc, -1);
        continue;
      }
      updateString(crc, layer.name);
      updateInt(crc, layer.isSignal ? 1 : 0);
      updateNullableDouble(crc, layer.zMm);
    }
  }

  private static void updateCommunication(CRC32 crc, Communication communication) {
    if (communication == null) {
      updateInt(crc, 0);
      return;
    }
    updateInt(crc, 1);
    updateInt(crc, communication.unit == null ? -1 : communication.unit.ordinal());
    updateInt(crc, communication.resolution);
  }

  private static void updateRules(CRC32 crc, BoardRules rules, int layerCount) {
    if (rules == null) {
      updateInt(crc, 0);
      return;
    }
    updateInt(crc, 1);
    updateInt(crc, rules.getMinAllowedTraceHalfWidth());
    updateInt(crc, rules.getHoleClearance());
    updateInt(crc, rules.getMinHoleToHole());
    updateInt(crc, rules.isExactCopper() ? 1 : 0);
    updateInt(crc, rules.isViaInPad() ? 1 : 0);
    updateInt(crc, rules.isViaTouchingPad() ? 1 : 0);
    updateInt(crc, rules.getIgnoreConduction() ? 1 : 0);
    updateInt(crc, rules.getUseSlowAutorouteAlgorithm() ? 1 : 0);
    updateDouble(crc, rules.getPinEdgeToTurnDist());
    AngleRestriction angleRestriction = rules.getTraceAngleRestriction();
    updateInt(crc, angleRestriction == null ? -1 : angleRestriction.ordinal());
    updateClearanceMatrix(crc, rules.clearanceMatrix, layerCount);
    updateNetClasses(crc, rules.netClasses, layerCount);
    updateViaInfos(crc, rules.viaInfos);
    updateViaRules(crc, rules.viaRules);
    updateDifferentialPairs(crc, rules.differentialPairs);
  }

  private static void updateClearanceMatrix(
      CRC32 crc, ClearanceMatrix clearanceMatrix, int layerCount) {
    if (clearanceMatrix == null) {
      updateInt(crc, 0);
      return;
    }
    int classCount = clearanceMatrix.getClassCount();
    updateInt(crc, classCount);
    updateInt(crc, layerCount);
    for (int classIndex = 0; classIndex < classCount; classIndex++) {
      updateString(crc, clearanceMatrix.getName(classIndex));
    }
    for (int firstClass = 0; firstClass < classCount; firstClass++) {
      for (int secondClass = 0; secondClass < classCount; secondClass++) {
        for (int layer = 0; layer < layerCount; layer++) {
          updateInt(crc, clearanceMatrix.getValue(firstClass, secondClass, layer, false));
        }
      }
    }
  }

  private static void updateNetClasses(CRC32 crc, NetClasses netClasses, int layerCount) {
    int count = netClasses == null ? 0 : netClasses.count();
    updateInt(crc, count);
    for (int index = 0; index < count; index++) {
      updateNetClass(crc, netClasses.get(index), layerCount);
    }
  }

  private static void updateNetClass(CRC32 crc, NetClass netClass, int layerCount) {
    if (netClass == null) {
      updateInt(crc, -1);
      return;
    }
    updateString(crc, netClass.getName());
    for (int layer = 0; layer < layerCount; layer++) {
      updateInt(crc, netClass.getTraceHalfWidth(layer));
      updateInt(crc, netClass.isActiveRoutingLayer(layer) ? 1 : 0);
    }
    updateInt(crc, netClass.getTraceClearanceClass());
    updateInt(crc, netClass.isShoveFixed() ? 1 : 0);
    updateInt(crc, netClass.getPullTight() ? 1 : 0);
    updateInt(crc, netClass.getIgnoreCyclesWithAreas() ? 1 : 0);
    updateInt(crc, netClass.isIgnoredByAutorouter ? 1 : 0);
    updateInt(crc, netClass.isRoutedFirst ? 1 : 0);
    updateDouble(crc, netClass.getMinimumTraceLength());
    updateDouble(crc, netClass.getMaximumTraceLength());
    updateString(crc, netClass.getMeanderConstraint().toString());
    ViaRule viaRule = netClass.getViaRule();
    updateString(crc, viaRule == null ? null : viaRule.name);
    DefaultItemClearanceClasses defaults = netClass.defaultItemClearanceClasses;
    for (DefaultItemClearanceClasses.ItemClass itemClass :
        DefaultItemClearanceClasses.ItemClass.values()) {
      updateInt(crc, defaults.get(itemClass));
    }
  }

  private static void updateViaInfos(CRC32 crc, ViaInfos viaInfos) {
    int count = viaInfos == null ? 0 : viaInfos.count();
    updateInt(crc, count);
    for (int index = 0; index < count; index++) {
      updateViaInfo(crc, viaInfos.get(index));
    }
  }

  private static void updateViaInfo(CRC32 crc, ViaInfo viaInfo) {
    if (viaInfo == null) {
      updateInt(crc, -1);
      return;
    }
    updateString(crc, viaInfo.getName());
    Padstack padstack = viaInfo.getPadstack();
    updateInt(crc, padstack == null ? -1 : padstack.id);
    updateInt(crc, viaInfo.getClearanceClassIndex());
    updateInt(crc, viaInfo.attachSmdAllowed() ? 1 : 0);
  }

  private static void updateViaRules(CRC32 crc, List<ViaRule> viaRules) {
    int count = viaRules == null ? 0 : viaRules.size();
    updateInt(crc, count);
    for (ViaRule viaRule : viaRules) {
      if (viaRule == null) {
        updateInt(crc, -1);
        continue;
      }
      updateString(crc, viaRule.name);
      updateInt(crc, viaRule.viaCount());
      for (int index = 0; index < viaRule.viaCount(); index++) {
        updateViaInfo(crc, viaRule.getVia(index));
      }
    }
  }

  private static void updateDifferentialPairs(CRC32 crc, DifferentialPairs differentialPairs) {
    int count = differentialPairs == null ? 0 : differentialPairs.count();
    updateInt(crc, count);
    if (count == 0) {
      return;
    }
    List<DifferentialPair> pairs = new ArrayList<>(differentialPairs.all());
    pairs.sort(Comparator.comparing(Object::toString));
    for (DifferentialPair pair : pairs) {
      updateString(crc, pair.toString());
    }
  }

  private static void updatePadstacks(CRC32 crc, Padstacks padstacks) {
    int count = padstacks == null ? 0 : padstacks.count();
    updateInt(crc, count);
    for (int id = 1; id <= count; id++) {
      updatePadstack(crc, padstacks.get(id));
    }
  }

  private static void updatePadstack(CRC32 crc, Padstack padstack) {
    if (padstack == null) {
      updateInt(crc, -1);
      return;
    }
    updateInt(crc, padstack.id);
    updateString(crc, padstack.name);
    updateInt(crc, padstack.fromLayer());
    updateInt(crc, padstack.toLayer());
    updateInt(crc, padstack.attachAllowed ? 1 : 0);
    updateInt(crc, padstack.placedAbsolute ? 1 : 0);
    updateInt(crc, padstack.holeOnly ? 1 : 0);
    updateInt(crc, padstack.hasNonConvexGeometry() ? 1 : 0);
    updateDouble(crc, padstack.getDrillRadius());
    updateNullableDouble(crc, padstack.getExplicitDrillRadius());
    for (int layer = 0; layer < padstack.boardLayerCount(); layer++) {
      updateArea(crc, padstack.getShape(layer));
      var auxiliaryShapes = padstack.getAuxiliaryShapes(layer);
      if (auxiliaryShapes == null) {
        updateInt(crc, 0);
      } else {
        updateInt(crc, auxiliaryShapes.length);
        for (var auxiliaryShape : auxiliaryShapes) {
          updateArea(crc, auxiliaryShape);
        }
      }
    }
  }

  private static void updatePackages(CRC32 crc, Packages packages) {
    int count = packages == null ? 0 : packages.count();
    updateInt(crc, count);
    for (int id = 1; id <= count; id++) {
      updatePackage(crc, packages.get(id));
    }
  }

  private static void updatePackage(CRC32 crc, Package pkg) {
    if (pkg == null) {
      updateInt(crc, -1);
      return;
    }
    updateInt(crc, pkg.id);
    updateString(crc, pkg.name);
    updateInt(crc, pkg.isFront ? 1 : 0);
    updateInt(crc, pkg.pinCount());
    for (int pinIndex = 0; pinIndex < pkg.pinCount(); pinIndex++) {
      Package.Pin pin = pkg.getPin(pinIndex);
      if (pin == null) {
        updateInt(crc, -1);
        continue;
      }
      updateString(crc, pin.name);
      updateInt(crc, pin.padstackId);
      updateVector(crc, pin.relativeLocation);
      updateFloatPoint(crc, pin.getExactRelativeLocation());
      updateDouble(crc, pin.rotationInDegree);
    }
    Shape[] outline = pkg.outline;
    if (outline == null) {
      updateInt(crc, 0);
    } else {
      updateInt(crc, outline.length);
      for (Shape shape : outline) {
        updateArea(crc, shape);
      }
    }
    double[] outlineWidths = pkg.outlineWidths;
    updateInt(crc, outlineWidths == null ? 0 : outlineWidths.length);
    if (outlineWidths != null) {
      for (double width : outlineWidths) {
        updateDouble(crc, width);
      }
    }
    boolean[] outlineIsClosed = pkg.outlineIsClosed;
    updateInt(crc, outlineIsClosed == null ? 0 : outlineIsClosed.length);
    if (outlineIsClosed != null) {
      for (boolean closed : outlineIsClosed) {
        updateInt(crc, closed ? 1 : 0);
      }
    }
    updateKeepouts(crc, pkg.keepouts);
    updateKeepouts(crc, pkg.viaKeepouts);
    updateKeepouts(crc, pkg.placeKeepoutArr);
  }

  private static void updateKeepouts(CRC32 crc, Package.Keepout[] keepouts) {
    updateInt(crc, keepouts == null ? 0 : keepouts.length);
    if (keepouts == null) {
      return;
    }
    for (Package.Keepout keepout : keepouts) {
      if (keepout == null) {
        updateInt(crc, -1);
        continue;
      }
      updateString(crc, keepout.name);
      updateInt(crc, keepout.layer);
      updateArea(crc, keepout.area);
    }
  }

  private static void updateLogicalParts(CRC32 crc, LogicalParts logicalParts) {
    int count = logicalParts == null ? 0 : logicalParts.count();
    updateInt(crc, count);
    for (int id = 1; id <= count; id++) {
      LogicalPart logicalPart = logicalParts.get(id);
      if (logicalPart == null) {
        updateInt(crc, -1);
        continue;
      }
      updateInt(crc, logicalPart.id);
      updateString(crc, logicalPart.name);
      updateInt(crc, logicalPart.pinCount());
      for (int pinIndex = 0; pinIndex < logicalPart.pinCount(); pinIndex++) {
        LogicalPart.PartPin partPin = logicalPart.getPin(pinIndex);
        if (partPin == null) {
          updateInt(crc, -1);
          continue;
        }
        updateInt(crc, partPin.pinIndex);
        updateString(crc, partPin.pinName);
        updateString(crc, partPin.gateName);
        updateInt(crc, partPin.gateSwapCode);
        updateString(crc, partPin.gatePinName);
        updateInt(crc, partPin.gatePinSwapCode);
      }
    }
  }

  private static void updateComponents(CRC32 crc, Components components) {
    updateInt(crc, components != null && components.getFlipStyleRotateFirst() ? 1 : 0);
    int count = components == null ? 0 : components.count();
    updateInt(crc, count);
    if (count == 0) {
      return;
    }
    List<Component> allComponents = new ArrayList<>();
    for (Component component : components.getAll()) {
      allComponents.add(component);
    }
    allComponents.sort(Comparator.comparingInt(component -> component.id));
    for (Component component : allComponents) {
      updateInt(crc, component.id);
      updateString(crc, component.name);
      updateString(crc, component.getPartNumber());
      updateInt(crc, component.positionFixed ? 1 : 0);
      updateInt(crc, component.placedOnFront() ? 1 : 0);
      updateDouble(crc, component.getRotationInDegree());
      updateFloatPoint(crc, component.getExactLocation());
      Package pkg = component.getPackage();
      updateInt(crc, pkg == null ? -1 : pkg.id);
      updateString(crc, pkg == null ? null : pkg.name);
      LogicalPart logicalPart = component.getLogicalPart();
      updateInt(crc, logicalPart == null ? -1 : logicalPart.id);
      updateString(crc, logicalPart == null ? null : logicalPart.name);
    }
  }

  private static void updateItem(CRC32 crc, Item item) {
    updateInt(crc, item.getId());
    updateInt(crc, item.getBoardItemType().ordinal());
    updateInt(crc, item.firstLayer());
    updateInt(crc, item.lastLayer());
    updateInt(crc, item.getComponentId());
    updateInt(crc, item.getFixedState() == null ? -1 : item.getFixedState().ordinal());
    updateInt(crc, item.clearanceClassIndex());

    int netCount = item.netCount();
    int[] netNumbers = new int[netCount];
    for (int i = 0; i < netCount; i++) {
      netNumbers[i] = item.getNetNumber(i);
    }
    Arrays.sort(netNumbers);
    updateInt(crc, netCount);
    for (int netNumber : netNumbers) {
      updateInt(crc, netNumber);
    }

    if (item instanceof PolylineTrace trace) {
      updateInt(crc, trace.getHalfWidth());
      updatePolyline(crc, trace.polyline());
    } else if (item instanceof DrillItem drill) {
      updatePoint(crc, drill.getCenter());
      Padstack padstack =
          item instanceof Pin pin
              ? pin.getPadstack()
              : item instanceof Via via ? via.getPadstack() : null;
      if (padstack == null) {
        updateInt(crc, 0);
      } else {
        updateInt(crc, 1);
        updateInt(crc, padstack.id);
        updateString(crc, padstack.name);
      }
      if (item instanceof Pin pin) {
        updateInt(crc, pin.getPinIndex());
        updateString(crc, pin.name());
      }
      updateBox(crc, item.boundingBox());
    } else if (item instanceof ObstacleArea area) {
      updateString(crc, area.name);
      updateBox(crc, item.boundingBox());
      updateArea(crc, area.getArea());
      if (area instanceof ConductionArea conductionArea) {
        updateInt(crc, conductionArea.getIsFilled() ? 1 : 0);
        updateInt(crc, conductionArea.getIsObstacle() ? 1 : 0);
        updateInt(crc, conductionArea.getFillClearance());
        updateInt(crc, conductionArea.getFillMinWidth());
        updateInt(crc, conductionArea.getFillEdgeClearance());
        updateInt(crc, conductionArea.hasCornerFillets() ? 1 : 0);
        updateInt(crc, conductionArea.getCornerSmoothing());
        PadPlaneConnection.Mode padConnection = conductionArea.getPadConnection();
        updateInt(crc, padConnection == null ? -1 : padConnection.ordinal());
        updateInt(crc, conductionArea.getThermalGap());
        updateInt(crc, conductionArea.getThermalSpokeWidth());
      }
    } else if (item instanceof BoardOutline outline) {
      updateInt(crc, outline.keepoutOutsideOutlineGenerated() ? 1 : 0);
      updateOutline(crc, outline);
    } else {
      updateBox(crc, item.boundingBox());
    }
  }

  private static void updateOutline(CRC32 crc, BoardOutline outline) {
    int shapeCount = outline.shapeCount();
    updateInt(crc, shapeCount);
    for (int shapeIndex = 0; shapeIndex < shapeCount; shapeIndex++) {
      PolylineShape shape = outline.getShape(shapeIndex);
      if (shape == null) {
        updateInt(crc, -1);
        continue;
      }
      int lineCount = shape.borderLineCount();
      updateInt(crc, lineCount);
      for (int lineIndex = 0; lineIndex < lineCount; lineIndex++) {
        Line line = shape.borderLine(lineIndex);
        updatePoint(crc, line.a);
        updatePoint(crc, line.b);
      }
    }
  }

  private static void updateArea(CRC32 crc, Area area) {
    if (area == null) {
      updateInt(crc, 0);
      return;
    }
    updateInt(crc, 1);
    updateString(crc, area.getClass().getName());
    updateBox(crc, area.boundingBox());
    updateCorners(crc, area.cornerApproxArr());
    Shape border = area.getBorder();
    if (border != null && border != area) {
      updateShape(crc, border);
    }
    Shape[] holes = area.getHoles();
    updateInt(crc, holes == null ? 0 : holes.length);
    if (holes != null) {
      for (Shape hole : holes) {
        updateShape(crc, hole);
      }
    }
  }

  private static void updateShape(CRC32 crc, Shape shape) {
    if (shape == null) {
      updateInt(crc, 0);
      return;
    }
    updateInt(crc, 1);
    updateString(crc, shape.getClass().getName());
    updateBox(crc, shape.boundingBox());
    updateCorners(crc, shape.cornerApproxArr());
  }

  private static void updateCorners(CRC32 crc, FloatPoint[] corners) {
    if (corners == null) {
      updateInt(crc, 0);
      return;
    }
    updateInt(crc, corners.length);
    for (FloatPoint corner : corners) {
      updateDouble(crc, corner.x);
      updateDouble(crc, corner.y);
    }
  }

  private static void updatePolyline(CRC32 crc, Polyline polyline) {
    if (polyline == null) {
      updateInt(crc, -1);
      return;
    }
    updateInt(crc, polyline.lines.length);
    for (Line line : polyline.lines) {
      updatePoint(crc, line.a);
      updatePoint(crc, line.b);
    }
  }

  private static void updateBox(CRC32 crc, IntBox box) {
    if (box == null) {
      updateInt(crc, 0);
      return;
    }
    updateInt(crc, 1);
    updatePoint(crc, box.ll);
    updatePoint(crc, box.ur);
  }

  private static void updatePoint(CRC32 crc, Point point) {
    if (point == null) {
      updateInt(crc, 0);
      return;
    }
    updateInt(crc, 1);
    if (point instanceof IntPoint intPoint) {
      updateInt(crc, intPoint.x);
      updateInt(crc, intPoint.y);
    } else {
      var exact = point.exactCoordinates();
      updateBigInteger(crc, exact.x());
      updateBigInteger(crc, exact.y());
      updateBigInteger(crc, exact.z());
    }
  }

  private static void updateVector(CRC32 crc, Vector vector) {
    if (vector == null) {
      updateInt(crc, 0);
      return;
    }
    updateInt(crc, 1);
    if (vector instanceof IntVector intVector) {
      updateInt(crc, intVector.x);
      updateInt(crc, intVector.y);
    } else {
      RationalVector rationalVector = (RationalVector) vector;
      updateBigInteger(crc, rationalVector.x);
      updateBigInteger(crc, rationalVector.y);
      updateBigInteger(crc, rationalVector.z);
    }
  }

  private static void updateFloatPoint(CRC32 crc, FloatPoint point) {
    if (point == null) {
      updateInt(crc, 0);
      return;
    }
    updateInt(crc, 1);
    updateDouble(crc, point.x);
    updateDouble(crc, point.y);
  }

  private static void updateBigInteger(CRC32 crc, BigInteger value) {
    byte[] bytes = value.toByteArray();
    updateInt(crc, bytes.length);
    crc.update(bytes);
  }

  private static void updateString(CRC32 crc, String value) {
    if (value == null) {
      updateInt(crc, -1);
      return;
    }
    byte[] bytes = value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    updateInt(crc, bytes.length);
    crc.update(bytes);
  }

  private static void updateDouble(CRC32 crc, double value) {
    long bits = Double.doubleToLongBits(value);
    updateInt(crc, (int) (bits >>> 32));
    updateInt(crc, (int) bits);
  }

  private static void updateNullableDouble(CRC32 crc, Double value) {
    if (value == null) {
      updateInt(crc, 0);
      return;
    }
    updateInt(crc, 1);
    updateDouble(crc, value);
  }

  private static void updateInt(CRC32 crc, int value) {
    crc.update((value >>> 24) & 0xFF);
    crc.update((value >>> 16) & 0xFF);
    crc.update((value >>> 8) & 0xFF);
    crc.update(value & 0xFF);
  }

  /**
   * Loads a board design from a Specctra DSN (Design) format file.
   *
   * <p>The DSN format is an industry-standard PCB interchange format that describes:
   *
   * <ul>
   *   <li>Board physical structure (layers, outline, stackup)
   *   <li>Component placement and footprints
   *   <li>Net definitions and connectivity
   *   <li>Design rules and constraints
   *   <li>Existing routing (if any)
   * </ul>
   *
   * <p><strong>Loading Process:</strong>
   *
   * <ol>
   *   <li>Parse the DSN file and create board structure
   *   <li>Apply board-specific optimizations to router settings
   *   <li>Reduce/optimize net data structures
   *   <li>Calculate and store initial board checksum
   *   <li>Send analytics about the loaded board
   * </ol>
   *
   * <p><strong>Integration Parameters:</strong> The {@code boardObservers} and {@code idGenerator}
   * parameters support embedding Freerouting into host CAD systems, allowing:
   *
   * <ul>
   *   <li>Real-time synchronization of board changes with the host
   *   <li>Consistent item identification across systems
   * </ul>
   *
   * <p><strong>Error Handling:</strong> Returns subclass of {@link BoardReadResult} (like {@link
   * app.freerouting.io.BoardReadResult.ParseError} or {@link
   * app.freerouting.io.BoardReadResult.IoError}) if:
   *
   * <ul>
   *   <li>Input stream is null or invalid
   *   <li>DSN file is corrupted or malformed
   *   <li>File format version is not supported
   *   <li>I/O errors occur during reading
   * </ul>
   *
   * <p><strong>Side Effects:</strong> On success, replaces any existing board and updates router
   * settings to match the new board's characteristics (layer count, optimizations).
   *
   * @param inputStream the input stream containing DSN file data (will be closed after reading)
   * @param boardObservers optional observers for board item changes (can be null for standalone
   *     use)
   * @param idGenerator optional ID generator for board items (can be null)
   * @return the read result indicating success, warnings, or errors
   * @see app.freerouting.io.specctra.DsnReader#readBoard
   * @see BoardObservers
   */
  public BoardReadResult loadFromSpecctraDsn(
      InputStream inputStream, BoardObservers boardObservers, IdGenerator idGenerator) {
    return loadFromSpecctraDsn(inputStream, boardObservers, idGenerator, DsnReadOptions.DEFAULT);
  }

  /** Loads a DSN with allocation options resolved before parsing by job orchestration. */
  public BoardReadResult loadFromSpecctraDsn(
      InputStream inputStream,
      BoardObservers boardObservers,
      IdGenerator idGenerator,
      DsnReadOptions options) {
    if (inputStream == null) {
      return new BoardReadResult.IoError(new java.io.IOException("inputStream is null"));
    }

    try {
      String inputFilename =
          this.routingJob != null && this.routingJob.input != null
              ? this.routingJob.input.getFilename()
              : null;
      if (this.routingJob != null) {
        this.routingJob.logInfo(
            "Loading board file"
                + (inputFilename != null ? " '" + inputFilename + "'" : "")
                + "...");
      } else {
        FRLogger.info(
            "Loading board file"
                + (inputFilename != null ? " '" + inputFilename + "'" : "")
                + "...");
      }
      BoardReadResult dsnResult =
          DsnReader.readBoard(inputStream, boardObservers, idGenerator, inputFilename, options);

      applyParsedBoardResult(dsnResult, inputFilename, "DSN");
      return dsnResult;

    } catch (Exception e) {
      routingJob.logError("There was an error while reading DSN file.", e);
      return new BoardReadResult.IoError(new java.io.IOException("Error reading DSN file", e));
    }
  }

  /**
   * Applies a previously parsed board read result to this manager without performing I/O. Used by
   * the GUI to finish loading on the EDT after background parsing.
   */
  public BoardReadResult applyParsedBoardResult(
      BoardReadResult dsnResult, String inputFilename, String analyticsFormat) {
    if (dsnResult instanceof BoardReadResult.Success success) {
      this.board = (RoutingBoard) success.board();
    } else if (dsnResult instanceof BoardReadResult.OutlineMissing outlineMissing) {
      this.board = (RoutingBoard) outlineMissing.board();
    } else {
      if (routingJob != null) {
        if (dsnResult instanceof BoardReadResult.IoError ioError) {
          routingJob.logError("There was an IO error while reading board file.", ioError.cause());
        } else if (dsnResult instanceof BoardReadResult.ParseError parseError) {
          routingJob.logError(
              "There was a parse error while reading board file at '"
                  + parseError.location()
                  + "': "
                  + parseError.detail(),
              null);
        }
      }
      return dsnResult;
    }

    applyRouterSettingsForLoadedBoard();
    applyImmediatePostLoadProcessing();
    scheduleDeferredPostLoadProcessing(inputFilename, analyticsFormat);
    return dsnResult;
  }

  void applyRouterSettingsForLoadedBoard() {
    if (this.board != null && this.routingJob != null) {
      int boardLayerCount = this.board.getLayerCount();
      if (this.routingJob.routerSettings.getLayerCount() != boardLayerCount) {
        this.routingJob.routerSettings.setLayerCount(boardLayerCount);
      }
      this.routingJob.routerSettings.applyBoardSpecificOptimizations(this.board);
      this.routingJob.routerSettings.applyNetClassExclusions(this.board);
      applyKiCadDesignRules();
      applyKiCadProjectMinTrackWidth();
      applyKiCadZoneFillRules();
      applyKiCadNetlessCopper();
      applyCopperToEdgeClearanceOverride();
      applyHoleClearanceOverride();
      applyHoleToHole();
      applyExactCopperOverride();
      applyViaInPadAutoDetection();
      applyPlaneNetsOverride();
      applyPlaneAsObstacleOverride();
      applyClearanceToleranceOverride();
      applyMeanderSettingsOverride();
    }
  }

  void applyImmediatePostLoadProcessing() {
    if (this.board == null) {
      return;
    }
    this.board.expandBoundingBoxToIncludeAllItems();
    this.board.reduceNetsOfRouteItems();
    boolean isKicadBoard =
        this.routingJob != null
            && this.routingJob.input != null
            && this.routingJob.input.format == FileFormat.KICAD_DESIGN_JSON;
    boolean fixKicadFootprints =
        this.routingJob != null
            && this.routingJob.routerSettings != null
            && Boolean.TRUE.equals(this.routingJob.routerSettings.fixKicadFootprints);
    int[] tiePads = new int[1];
    int assigned = this.board.connectNetlessPads(isKicadBoard, fixKicadFootprints, tiePads);
    if (assigned > 0) {
      FRLogger.info(
          assigned
              + " netless pad(s) overlapping a netted pad take that pad's net"
              + (tiePads[0] > 0 ? " (" + tiePads[0] + " tie pad(s) carry several nets)" : "")
              + ".");
    }
    int netTieClusters = this.board.clusterNetTies();
    if (netTieClusters > 0) {
      FRLogger.info(netTieClusters + " multi-pin net-tie cluster(s) identified and indexed.");
    }
    validatePowerPlanes();
    validateBoardDesignErrors();
    DifferentialPairDetector.detectAndRegister(this.board.rules);
    // NOTE: The full-board DRC (getAllClearanceViolations) is O(n²) and is deferred to the
    // background thread in scheduleDeferredPostLoadProcessing() to avoid blocking every board
    // load (including GUI loads) on large designs.
  }

  private void scheduleDeferredPostLoadProcessing(String inputFilename, String analyticsFormat) {
    if (this.board == null) {
      return;
    }
    RoutingBoard loadedBoard = this.board;
    final java.util.concurrent.CompletableFuture<Void> future =
        new java.util.concurrent.CompletableFuture<>();
    loadedBoard.postLoadFuture = future;
    HeadlessBoardManager manager = this;
    Thread.ofVirtual()
        .name("board-post-load")
        .start(
            () -> {
              try {
                var boardStats = new BoardStatistics(loadedBoard, null, false, false);
                FRTelemetry.fileLoaded(analyticsFormat, GSON.toJson(boardStats));
                FRTelemetry.boardLoaded(
                    loadedBoard.communication.specctraParserInfo.hostCad,
                    loadedBoard.communication.specctraParserInfo.hostVersion,
                    loadedBoard.getLayerCount(),
                    loadedBoard.components.count(),
                    loadedBoard.rules.nets.maxNetNumber());
                manager.originalBoardChecksum = manager.calculateCrc32ForBoard(loadedBoard);
                if (isCounterpartComparisonEnabled(GlobalSettings.current())) {
                  String counterpartSource =
                      manager.routingJob != null && manager.routingJob.input != null
                          ? manager.routingJob.input.getAbsolutePath()
                          : inputFilename;
                  compareCounterpartBoardIfPresent(loadedBoard, counterpartSource);
                }
                // Run the full-board DRC here (O(n²)) so it does not block the load path.
                var drc = new app.freerouting.drc.DesignRulesChecker(loadedBoard, null);
                var violations = drc.getAllClearanceViolations();
                loadedBoard.preExistingClearanceViolationsCount = violations.size();
                int unfixable = 0;
                for (var v : violations) {
                  if (v.isUnfixable()) {
                    unfixable++;
                  }
                }
                loadedBoard.unfixableClearanceViolationsCount = unfixable;
                loadedBoard.clearanceBaseline =
                    new app.freerouting.drc.ClearanceBaseline(violations);
                if (!violations.isEmpty()) {
                  warnPreExistingClearanceViolations(loadedBoard, violations);
                }
                future.complete(null);
              } catch (Throwable e) {
                future.completeExceptionally(e);
                FRLogger.error("Deferred post-load processing failed", e);
              }
            });
  }

  /**
   * Loads a board design from a KiCad JSON format file/stream.
   *
   * @param inputStream the input stream containing KiCad JSON data (will be closed after reading)
   * @param boardObservers optional observers for board item changes (can be null)
   * @param idGenerator optional ID generator for board items (can be null)
   * @return the read result indicating success, warnings, or errors
   */
  public BoardReadResult loadFromKiCadJson(
      InputStream inputStream, BoardObservers boardObservers, IdGenerator idGenerator) {
    if (inputStream == null) {
      return new BoardReadResult.IoError(new java.io.IOException("inputStream is null"));
    }

    String inputFilename =
        this.routingJob != null && this.routingJob.input != null
            ? this.routingJob.input.getFilename()
            : null;
    if (this.routingJob != null) {
      this.routingJob.logInfo(
          "Loading board file" + (inputFilename != null ? " '" + inputFilename + "'" : "") + "...");
    } else {
      FRLogger.info(
          "Loading board file" + (inputFilename != null ? " '" + inputFilename + "'" : "") + "...");
    }

    try (java.io.Reader reader =
        new java.io.InputStreamReader(inputStream, java.nio.charset.StandardCharsets.UTF_8)) {
      BoardReadResult dsnResult = KiCadJsonReader.readBoard(reader, boardObservers, idGenerator);
      applyParsedBoardResult(dsnResult, inputFilename, "KICAD_JSON");
      return dsnResult;

    } catch (Exception e) {
      routingJob.logError("There was an error while reading KiCad JSON file.", e);
      return new BoardReadResult.IoError(
          new java.io.IOException("Error reading KiCad JSON file", e));
    }
  }

  /**
   * Writes the routing results to a Specctra SES (Session) format file.
   *
   * <p>The SES format is the companion output format to DSN, containing:
   *
   * <ul>
   *   <li>All routed traces and their exact paths
   *   <li>Via placements and layer transitions
   *   <li>Routing modifications to original design
   *   <li>Completion status and statistics
   * </ul>
   *
   * <p><strong>Typical Workflow:</strong>
   *
   * <ol>
   *   <li>CAD tool exports design as DSN file
   *   <li>Freerouting loads DSN and performs autorouting
   *   <li>Freerouting exports results as SES file
   *   <li>CAD tool imports SES to update design with routing
   * </ol>
   *
   * <p><strong>Post-Save Operations:</strong> On successful save:
   *
   * <ul>
   *   <li>Updates {@link #originalBoardChecksum} to reflect the saved state
   *   <li>Marks the board as having no unsaved changes
   * </ul>
   *
   * <p><strong>Note:</strong> The output stream is NOT closed by this method. The caller is
   * responsible for closing it.
   *
   * @param outputStream the stream to write SES data to (caller must close)
   * @param designName the design name to include in the SES file header
   * @return true if save was successful, false if an error occurred
   * @see SesWriter#write
   * @see #loadFromSpecctraDsn
   */
  public boolean saveAsSpecctraSessionSes(OutputStream outputStream, String designName) {
    boolean wasSaveSuccessful = exportSpecctraSessionSes(outputStream, designName);

    if (wasSaveSuccessful) {
      originalBoardChecksum = calculateCrc32();
    }

    return wasSaveSuccessful;
  }

  /**
   * Writes the current routing board state as a Specctra session (.ses) without recording it as the
   * saved state.
   *
   * <p>Produces the same bytes as {@link #saveAsSpecctraSessionSes}, but leaves {@link
   * #originalBoardChecksum} untouched, so the saved-state checksum is not recomputed. Meant for
   * output snapshots published while a job is still routing.
   *
   * @param outputStream the stream to write SES data to (caller must close)
   * @param designName the design name to include in the SES file header
   * @return true if the export was successful, false if an error occurred
   */
  public boolean exportSpecctraSessionSes(OutputStream outputStream, String designName) {
    try {
      SesWriter.write(this.getRoutingBoard(), outputStream, designName);
      return true;
    } catch (IOException e) {
      FRLogger.error("unable to write session file", e);
      return false;
    }
  }

  /**
   * Saves the current routing board state as an Autodesk Fusion script (.scr).
   *
   * @param outputStream target output stream for the script
   * @param designName name of the design
   * @return true if save was successful, false otherwise
   */
  public boolean saveAsFusionScriptScr(OutputStream outputStream, String designName) {
    return writeFusionScriptScr(outputStream, designName, true);
  }

  /**
   * Writes the current routing board state as an Autodesk Fusion script (.scr) without recording it
   * as the saved state; see {@link #exportSpecctraSessionSes}.
   *
   * @param outputStream target output stream for the script
   * @param designName name of the design
   * @return true if the export was successful, false otherwise
   */
  public boolean exportFusionScriptScr(OutputStream outputStream, String designName) {
    return writeFusionScriptScr(outputStream, designName, false);
  }

  private boolean writeFusionScriptScr(
      OutputStream outputStream, String designName, boolean recordSavedState) {
    try (java.io.ByteArrayOutputStream sesBaos = new java.io.ByteArrayOutputStream()) {
      boolean sessionWritten =
          recordSavedState
              ? saveAsSpecctraSessionSes(sesBaos, designName)
              : exportSpecctraSessionSes(sesBaos, designName);
      if (!sessionWritten) {
        return false;
      }
      try (java.io.ByteArrayInputStream sesBais =
          new java.io.ByteArrayInputStream(sesBaos.toByteArray())) {
        return app.freerouting.io.specctra.SesReader.saveSpecctraSessionSesAsFusionScriptScr(
            sesBais, outputStream, this.getRoutingBoard());
      }
    } catch (IOException e) {
      FRLogger.error("unable to write Fusion script file", e);
      return false;
    }
  }

  boolean conductionAreasOverlap(
      app.freerouting.board.model.items.ConductionArea ca1,
      app.freerouting.board.model.items.ConductionArea ca2) {
    app.freerouting.geometry.planar.TileShape[] pieces1 = ca1.getArea().splitToConvex();
    app.freerouting.geometry.planar.TileShape[] pieces2 = ca2.getArea().splitToConvex();
    if (pieces1 == null || pieces2 == null) {
      return false;
    }
    for (app.freerouting.geometry.planar.TileShape p1 : pieces1) {
      for (app.freerouting.geometry.planar.TileShape p2 : pieces2) {
        if (p1.intersects(p2)) {
          app.freerouting.geometry.planar.TileShape intersection = p1.intersection(p2);
          if (intersection != null && !intersection.isEmpty() && intersection.dimension() == 2) {
            return true;
          }
        }
      }
    }
    return false;
  }

  String getConductionAreaNetNames(app.freerouting.board.model.items.ConductionArea ca) {
    java.util.List<String> names = new java.util.ArrayList<>();
    for (int i = 0; i < ca.netCount(); i++) {
      int netNumber = ca.getNetNumber(i);
      app.freerouting.rules.Net net = this.board.rules.nets.get(netNumber);
      if (net != null) {
        names.add(net.name);
      } else {
        names.add(String.valueOf(netNumber));
      }
    }
    return String.join(", ", names);
  }

  void validatePowerPlanes() {
    if (this.board == null) {
      return;
    }

    boolean validationFailed = false;
    java.util.List<String> violations = new java.util.ArrayList<>();

    for (int i = 0; i < this.board.getLayerCount(); i++) {
      app.freerouting.board.model.structure.Layer layer = this.board.layerStructure.layers[i];
      if (!layer.isSignal) {
        final int layerIndex = i;

        // 1. Check for signal wires/traces
        long traceCount =
            this.board.getTraces().stream().filter(trace -> trace.getLayer() == layerIndex).count();
        if (traceCount > 0) {
          validationFailed = true;
          violations.add(
              "- Dedicated power layer '"
                  + layer.name
                  + "' contains "
                  + traceCount
                  + " signal wire(s)/trace(s).");
        }

        // 2. Check for at least one conduction area
        java.util.List<app.freerouting.board.model.items.ConductionArea> layerAreas =
            this.board.getConductionAreas().stream()
                .filter(ca -> ca.getLayer() == layerIndex)
                .toList();
        if (layerAreas.isEmpty()) {
          validationFailed = true;
          violations.add(
              "- Dedicated power layer '" + layer.name + "' has no conduction areas defined.");
        }

        // 3. Check for overlapping conduction areas
        for (int j = 0; j < layerAreas.size(); j++) {
          for (int k = j + 1; k < layerAreas.size(); k++) {
            if (conductionAreasOverlap(layerAreas.get(j), layerAreas.get(k))) {
              validationFailed = true;
              String nets1 = getConductionAreaNetNames(layerAreas.get(j));
              String nets2 = getConductionAreaNetNames(layerAreas.get(k));
              violations.add(
                  "- Dedicated power layer '"
                      + layer.name
                      + "' has overlapping conduction areas: "
                      + "Area (ID "
                      + layerAreas.get(j).getId()
                      + ", Net(s): ["
                      + nets1
                      + "]) and "
                      + "Area (ID "
                      + layerAreas.get(k).getId()
                      + ", Net(s): ["
                      + nets2
                      + "]) overlap.");
            }
          }
        }
      }
    }

    if (validationFailed) {
      StringBuilder sb = new StringBuilder();
      sb.append("Power-plane validation failed:\n");
      for (String violation : violations) {
        sb.append(violation).append("\n");
      }
      sb.append("\nProper Definition and Best Practices for Power Planes:\n")
          .append("1. What Belongs on a Power Plane:\n")
          .append(
              "   - Solid Copper Pours: A single, uninterrupted sheet of copper assigned to one "
                  + "voltage (e.g., +3.3V).\n")
          .append(
              "   - Split Planes: Multiple distinct voltage zones divided by thin isolation gaps "
                  + "(puzzle pieces).\n")
          .append(
              "   - Vias and Anti-Pads: Plated holes passing through the board, surrounded by "
                  + "circular voids (anti-pads) to prevent shorting.\n")
          .append(
              "   - Thermal Reliefs: Spoked connections for vias or pins that connect to the "
                  + "plane, facilitating soldering.\n")
          .append("2. Why Signal Wires/Traces are Banned:\n")
          .append(
              "   - Destroyed Return Paths: High-speed signals on adjacent layers couple to the "
                  + "solid plane below/above as return paths. Crossing a trace gap detours return "
                  + "currents, causing severe EMI and signal integrity issues.\n")
          .append(
              "   - Compromised Power Delivery: Power planes should provide the lowest impedance "
                  + "path. Routing traces chops up the copper, creating bottleneck restrictions "
                  + "and voltage drops.\n");

      FRLogger.warn(sb.toString());
    }
  }

  /**
   * Emits a WARNING that categorises all pre-existing clearance violations found in the loaded
   * board. The message distinguishes between unfixable violations (such as pin-to-pin,
   * pin-to-outline/keepout, and fixed traces/vias which Freerouting cannot resolve) and potentially
   * fixable violations (involving unfixed traces/vias). For each category, up to 5 violation pairs
   * are listed.
   */
  static void warnPreExistingClearanceViolations(
      RoutingBoard board, Collection<ClearanceViolation> violations) {
    FRLogger.warn(formatPreExistingClearanceViolationsWarning(board, violations));
  }

  /**
   * Formats the warning message for pre-existing clearance violations. Package-private for testing.
   */
  static String formatPreExistingClearanceViolationsWarning(
      RoutingBoard board, Collection<ClearanceViolation> violations) {
    List<ClearanceViolation> pinToPin = new ArrayList<>();
    List<ClearanceViolation> viaInSmdPad = new ArrayList<>();
    List<ClearanceViolation> pinToOutline = new ArrayList<>();
    List<ClearanceViolation> fixedRoute = new ArrayList<>();
    List<ClearanceViolation> otherUnfixable = new ArrayList<>();
    List<ClearanceViolation> potentiallyFixable = new ArrayList<>();

    for (var v : violations) {
      switch (v.getCategory()) {
        case PIN_TO_PIN -> pinToPin.add(v);
        case VIA_IN_SMD_PAD -> viaInSmdPad.add(v);
        case PIN_TO_OUTLINE_OR_KEEPOUT -> pinToOutline.add(v);
        case FIXED_ROUTE -> fixedRoute.add(v);
        case OTHER_UNFIXABLE -> otherUnfixable.add(v);
        case POTENTIALLY_FIXABLE -> potentiallyFixable.add(v);
        default -> {}
      }
    }

    int totalUnfixable =
        pinToPin.size()
            + viaInSmdPad.size()
            + pinToOutline.size()
            + fixedRoute.size()
            + otherUnfixable.size();

    StringBuilder sb = new StringBuilder();
    sb.append(
        String.format(
            "Design Warning: Board has %d pre-existing clearance violation(s) in the loaded"
                + " design (before routing):%n",
            violations.size()));

    if (totalUnfixable > 0) {
      sb.append(
          String.format(
              "  - %d unfixable violation(s) (cannot be resolved by Freerouting):%n",
              totalUnfixable));
      // Listed in full: a via in a pad is a fabrication defect the board author must find, and
      // it would otherwise hide among the clearance violations of the same fixed vias.
      appendViaInSmdPadViolations(sb, board, viaInSmdPad);
      appendCategoryViolations(sb, board, "pin-to-pin clearance violations", pinToPin);
      appendCategoryViolations(
          sb, board, "pin-to-keepout / board-outline clearance violations", pinToOutline);
      appendCategoryViolations(sb, board, "fixed trace/via clearance violations", fixedRoute);
      appendCategoryViolations(sb, board, "other unfixable clearance violations", otherUnfixable);
    } else {
      sb.append(String.format("  - 0 unfixable violation(s)%n"));
    }

    if (!potentiallyFixable.isEmpty()) {
      int count = potentiallyFixable.size();
      if (count <= 5) {
        sb.append(
            String.format(
                "  - %d potentially fixable violation(s) (involving unfixed traces/vias):%n",
                count));
      } else {
        sb.append(
            String.format(
                "  - %d potentially fixable violation(s) (involving unfixed traces/vias, first 5"
                    + " shown):%n",
                count));
      }
      appendViolationList(sb, board, potentiallyFixable, "      ");
    } else {
      sb.append(String.format("  - 0 potentially fixable violations%n"));
    }

    if (totalUnfixable > 0) {
      sb.append(
          String.format(
              "Notice: Freerouting does not modify component placement, board outlines, or fixed"
                  + " items.%nResolving these %d unfixable violation(s) is the responsibility of"
                  + " the board author in their EDA tool (e.g. KiCad).",
              totalUnfixable));
    } else {
      sb.append(
          "Notice: Freerouting will attempt to resolve potentially fixable violations by ripping"
              + " up and rerouting traces/vias.");
    }

    return sb.toString();
  }

  private static void appendCategoryViolations(
      StringBuilder sb,
      RoutingBoard board,
      String categoryTitle,
      List<ClearanceViolation> categoryViolations) {
    if (categoryViolations.isEmpty()) {
      return;
    }
    int count = categoryViolations.size();
    if (count <= 5) {
      sb.append(String.format("      * %d %s:%n", count, categoryTitle));
    } else {
      sb.append(String.format("      * %d %s (first 5 shown):%n", count, categoryTitle));
    }
    appendViolationList(sb, board, categoryViolations, "          ");
  }

  private static void appendViaInSmdPadViolations(
      StringBuilder sb, RoutingBoard board, List<ClearanceViolation> violations) {
    if (violations.isEmpty()) {
      return;
    }
    sb.append(String.format("      * %d fixed vias inside an SMD pad:%n", violations.size()));
    for (var v : violations) {
      Via via = v.viaInSmdPad();
      Item pad = v.firstItem == via ? v.secondItem : v.firstItem;
      sb.append(
          String.format(
              "          - %s <-> %s%s%n",
              describeViolationItem(board, via),
              describeViolationItem(board, pad),
              describePosition(board, via.getCenter().toFloat())));
    }
  }

  private static void appendViolationList(
      StringBuilder sb, RoutingBoard board, List<ClearanceViolation> violations, String indent) {
    int shown = Math.min(5, violations.size());
    for (int i = 0; i < shown; i++) {
      var v = violations.get(i);
      sb.append(
          String.format(
              "%s- %s <-> %s%s%n",
              indent,
              describeViolationItem(board, v.firstItem),
              describeViolationItem(board, v.secondItem),
              v.shape != null ? describePosition(board, v.shape.centreOfGravity()) : ""));
    }
    if (violations.size() > 5) {
      sb.append(String.format("%s... and %d more%n", indent, violations.size() - 5));
    }
  }

  /**
   * Formats a board point as {@code " at (x, y) unit"} in the coordinates and unit of the input
   * design, so the violation can be found in the EDA tool; empty when the board has no transform.
   */
  private static String describePosition(RoutingBoard board, FloatPoint point) {
    if (board == null
        || point == null
        || board.communication == null
        || board.communication.coordinateTransform == null) {
      return "";
    }
    double[] dsn = board.communication.coordinateTransform.boardToDsn(point);
    return String.format(
        " at (%s, %s) %s",
        formatCoordinate(dsn[0]), formatCoordinate(dsn[1]), board.communication.unit);
  }

  private static String formatCoordinate(double value) {
    BigDecimal rounded = BigDecimal.valueOf(value).setScale(4, RoundingMode.HALF_UP);
    return rounded.signum() == 0 ? "0" : rounded.stripTrailingZeros().toPlainString();
  }

  /**
   * Builds a human-readable descriptor for an item involved in a clearance violation, including its
   * net name if available.
   */
  private static String describeViolationItem(RoutingBoard board, Item item) {
    if (item == null) {
      return "(none)";
    }
    String name;
    if (item instanceof Pin pin) {
      Component comp =
          (board != null && board.components != null)
              ? board.components.get(pin.getComponentId())
              : null;
      String compName = comp != null ? comp.name : "?";
      String pinName =
          (comp != null && comp.getPackage() != null && pin.pinIndex < comp.getPackage().pinCount())
              ? comp.getPackage().getPin(pin.pinIndex).name
              : String.valueOf(pin.pinIndex);
      name = compName + "." + pinName;
    } else if (item instanceof BoardOutline) {
      name = "BoardOutline";
    } else if (item instanceof ComponentOutline co) {
      Component comp =
          (board != null && board.components != null)
              ? board.components.get(co.getComponentId())
              : null;
      name = "ComponentOutline(" + (comp != null ? comp.name : "?") + ")";
    } else if (item instanceof ObstacleArea) {
      name = "ObstacleArea#" + item.getId();
    } else if (item instanceof Trace) {
      name = (item.isUserFixed() ? "FixedTrace#" : "Trace#") + item.getId();
    } else if (item instanceof Via) {
      name = (item.isUserFixed() ? "FixedVia#" : "Via#") + item.getId();
    } else {
      name = item.getClass().getSimpleName() + "#" + item.getId();
    }

    String netName = null;
    if (board != null
        && board.rules != null
        && board.rules.nets != null
        && item.netNumbers != null
        && item.netNumbers.length > 0) {
      for (int netNo : item.netNumbers) {
        app.freerouting.rules.Net net = board.rules.nets.get(netNo);
        if (net != null && net.name != null && !net.name.isBlank()) {
          netName = net.name;
          break;
        }
      }
    }
    return netName != null ? name + " [net " + netName + "]" : name;
  }

  void validateBoardDesignErrors() {
    if (this.board == null) {
      return;
    }
    BoardOutline outline = this.board.getOutline();
    if (outline == null || outline.shapeCount() == 0) {
      FRLogger.warn(
          "Design Error: Board outline is missing. Routing without a defined board boundary may"
              + " lead to unconstrained routing or DRC issues.");
      return;
    }

    for (Pin pin : this.board.getPins()) {
      Point center = pin.getCenter();
      if (center != null && !outline.contains(center)) {
        Component comp = this.board.components.get(pin.getComponentId());
        String compName = comp != null ? comp.name : "Unknown";
        String pinName =
            (comp != null
                    && comp.getPackage() != null
                    && pin.pinIndex < comp.getPackage().pinCount())
                ? comp.getPackage().getPin(pin.pinIndex).name
                : String.valueOf(pin.pinIndex);
        FRLogger.warn(
            String.format(
                "Design Error: Component '%s' pin '%s' (ID %d) is outside board outline at %s.",
                compName, pinName, pin.getId(), center));
      }
    }
  }
}
