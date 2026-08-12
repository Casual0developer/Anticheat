package dev.anticheat;

import dev.anticheat.commands.AntiCheatCommand;
import dev.anticheat.listeners.*;
import dev.anticheat.managers.BanManager;
import dev.anticheat.managers.HistoryManager;
import dev.anticheat.managers.ViolationManager;
import dev.anticheat.managers.WhitelistManager;
import dev.anticheat.utils.ColorUtil;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class AntiCheatPlugin extends JavaPlugin {

    private static AntiCheatPlugin instance;

    private BanManager        banManager;
    private ViolationManager  violationManager;
    private WhitelistManager  whitelistManager;
    private HistoryManager    historyManager;

    // Listener references needed for per-listener cleanup in PlayerStateListener
    private FlyListener              flyListener;
    private ReachListener            reachListener;
    private SpeedListener            speedListener;
    private AirPlaceListener         airPlaceListener;
    private InventoryAttackListener  inventoryAttackListener;
    private MiscCheatListener        miscCheatListener;
    private AntiKnockbackListener    antiKnockbackListener;
    private NoFallListener           noFallListener;
    private InventoryWalkListener    inventoryWalkListener;
    private FastLadderListener       fastLadderListener;
    private SnowWalkListener         snowWalkListener;
    private ScaffoldListener         scaffoldListener;
    private ClickTpListener          clickTpListener;
    private VClipListener            vclipListener;
    private CritListener             critListener;
    private ImpossibleSprintListener impossibleSprintListener;

    private NoWebListener            noWebListener;
    private BoatFlyListener          boatFlyListener;
    private JetpackListener          jetpackListener;
    private CombatSimulationListener combatSimulationListener;
    private AntiMaceDamageListener   maceDamageListener;
    private ElytraFlightListener     elytraFlightListener;
    private TriggerBotListener       triggerBotListener;
    private MovementSimulationListener moveSimListener;
    private AntiTimerListener        antiTimerListener;

    private AntiFastBreakListener    antiFastBreakListener;


    @Override
    public void onEnable() {
        instance = this;

        saveDefaultConfig();
        reloadConfig();

        if (!getDataFolder().exists()) getDataFolder().mkdirs();

        // Managers — whitelist before ban, both before violation, history last
        this.whitelistManager  = new WhitelistManager(this);
        this.banManager        = new BanManager(this);
        this.violationManager  = new ViolationManager(this);
        this.historyManager    = new HistoryManager(this);

        // Listeners
        this.flyListener              = new FlyListener(this);
        this.reachListener            = new ReachListener(this);
        this.speedListener            = new SpeedListener(this);
        this.airPlaceListener         = new AirPlaceListener(this);
        this.inventoryAttackListener  = new InventoryAttackListener(this);
        this.miscCheatListener        = new MiscCheatListener(this);
        this.antiKnockbackListener    = new AntiKnockbackListener(this);
        this.noFallListener           = new NoFallListener(this);
        this.inventoryWalkListener    = new InventoryWalkListener(this);
        this.fastLadderListener       = new FastLadderListener(this);
        this.snowWalkListener         = new SnowWalkListener(this);
        this.scaffoldListener         = new ScaffoldListener(this);
        this.clickTpListener          = new ClickTpListener(this);
        this.vclipListener            = new VClipListener(this);
        this.critListener             = new CritListener(this);
        this.impossibleSprintListener = new ImpossibleSprintListener(this);

        this.noWebListener            = new NoWebListener(this);
        this.boatFlyListener          = new BoatFlyListener(this);
        this.jetpackListener          = new JetpackListener(this);
        this.combatSimulationListener = new CombatSimulationListener(this);
        this.maceDamageListener       = new AntiMaceDamageListener(this);
        this.elytraFlightListener     = new ElytraFlightListener(this);
        this.triggerBotListener       = new TriggerBotListener(this);
        this.moveSimListener          = new MovementSimulationListener(this);
        this.antiTimerListener        = new AntiTimerListener(this);

        this.antiFastBreakListener    = new AntiFastBreakListener(this);


        getServer().getPluginManager().registerEvents(flyListener,                   this);
        getServer().getPluginManager().registerEvents(reachListener,                 this);
        getServer().getPluginManager().registerEvents(speedListener,                 this);
        getServer().getPluginManager().registerEvents(airPlaceListener,              this);
        getServer().getPluginManager().registerEvents(inventoryAttackListener,       this);
        getServer().getPluginManager().registerEvents(miscCheatListener,             this);
        getServer().getPluginManager().registerEvents(antiKnockbackListener,         this);
        getServer().getPluginManager().registerEvents(noFallListener,                this);
        getServer().getPluginManager().registerEvents(inventoryWalkListener,         this);
        getServer().getPluginManager().registerEvents(fastLadderListener,            this);
        getServer().getPluginManager().registerEvents(snowWalkListener,              this);
        getServer().getPluginManager().registerEvents(scaffoldListener,              this);
        getServer().getPluginManager().registerEvents(clickTpListener,               this);
        getServer().getPluginManager().registerEvents(vclipListener,                 this);
        getServer().getPluginManager().registerEvents(critListener,                  this);
        getServer().getPluginManager().registerEvents(impossibleSprintListener,       this);

        getServer().getPluginManager().registerEvents(noWebListener,                 this);
        getServer().getPluginManager().registerEvents(boatFlyListener,               this);
        getServer().getPluginManager().registerEvents(jetpackListener,               this);
        getServer().getPluginManager().registerEvents(combatSimulationListener,    this);
        getServer().getPluginManager().registerEvents(maceDamageListener,            this);
        getServer().getPluginManager().registerEvents(elytraFlightListener,          this);
        getServer().getPluginManager().registerEvents(triggerBotListener,            this);
        getServer().getPluginManager().registerEvents(moveSimListener,               this);
        getServer().getPluginManager().registerEvents(antiTimerListener,             this);

        getServer().getPluginManager().registerEvents(antiFastBreakListener,         this);
        getServer().getPluginManager().registerEvents(new PlayerStateListener(this), this);

        // Commands
        AntiCheatCommand acCmd = new AntiCheatCommand(this);
        getCommand("anticheat").setExecutor(acCmd);
        getCommand("anticheat").setTabCompleter(acCmd);

        String mode = getConfig().getString("punishment.mode", "temp");
        String modeDisplay = switch (mode) {
            case "kick"       -> "Kick only";
            case "permanent"  -> "Permanent ban";
            case "alert"      -> "Alerts only (no action)";
            case "rubberband" -> "Rubberband (lagback)";
            default           -> "Temp ban (" + getConfig().getInt("ban.duration-days", 30) + "d)";
        };

        getLogger().info(ColorUtil.strip("&a[AntiCheat] Enabled — Bukkit 1.21.1"));
        getLogger().info(ColorUtil.strip("&a[AntiCheat] Punishment mode: " + modeDisplay));
        getLogger().info(ColorUtil.strip("&a[AntiCheat] Checks active: Fly, Speed, Reach, RangedReach, AirPlace, NoFall, "
                + "KillauraInventory, ZeroHungerSprint, SleepMovement, AntiKnockback, "
                + "FastLadder, SnowWalk, InventoryWalk, Scaffold, ClickTp, "
                + "VClip, Crit, ImpossibleSprint, NoWeb, BoatFly, Jetpack, Combat, FastBreak, MaceCheat, ElytraFlight, TriggerBot, MoveSim, Timer"));
    }

    @Override
    public void onDisable() {
        if (violationManager != null) violationManager.cleanup();
        getLogger().info("[AntiCheat] Disabled.");
    }

    // ── Flag alert — called by BanManager when a punishment fires ────────────

    /**
     * Sends a short flag alert to all online players with anticheat.admin.
     * The check name is simplified to plain English (e.g. "Flight" not
     * "Fly[ConsecUpTicks] upTicks=4/4") so admins get a clean summary.
     *
     * Can be disabled via flags.alerts-enabled: false in config.yml.
     */
    public void alertFlag(Player player, String rawCheck) {
        String simplified = simplifyCheck(rawCheck);
        String msg = ColorUtil.colorize(
                "&8[&cAntiCheat&8] &c⚑ &f" + player.getName()
                + " &7flagged for &c" + simplified);

        String recipient = getConfig().getString("flags.alerts-recipient", "staff");
        for (Player online : getServer().getOnlinePlayers()) {
            boolean send = switch (recipient) {
                case "all"  -> true;
                case "ops"  -> online.isOp();
                default     -> online.hasPermission("anticheat.admin"); // "staff"
            };
            if (send) online.sendMessage(msg);
        }
        getLogger().info("FLAG: " + player.getName() + " | " + simplified
                + " | (raw: " + rawCheck + ")");
    }

    /**
     * Maps raw internal check names to plain-English summaries.
     * Anything with technical detail appended (e.g. "upTicks=4/4") is stripped.
     */
    private String simplifyCheck(String check) {
        if (check.startsWith("Fly"))             return "Flight";
        if (check.startsWith("Speed"))           return "Speed";
        if (check.startsWith("Reach"))           return "Reach";
        if (check.startsWith("NoFall"))          return "No Fall";
        if (check.startsWith("InventoryWalk"))   return "Inventory Walk";
        if (check.startsWith("InventoryAttack")
         || check.startsWith("KillAura"))        return "Killaura";
        if (check.startsWith("AntiKnockback"))   return "Anti-Knockback";
        if (check.startsWith("AirPlace"))        return "Air Place";
        if (check.startsWith("FastLadder"))      return "Fast Ladder";
        if (check.startsWith("SnowWalk"))        return "Snow Walk";
        if (check.startsWith("ZeroHunger"))      return "Zero Hunger Sprint";
        if (check.startsWith("Sleep"))           return "Sleep Movement";
        if (check.startsWith("Scaffold"))        return "Scaffold";
        if (check.startsWith("ClickTp"))         return "Click Teleport";
        if (check.startsWith("VClip"))           return "Vertical Clip";
        if (check.startsWith("HFlight"))         return "Flight";
        if (check.startsWith("Crit"))            return "Criticals";
        if (check.startsWith("ImpossibleSprint"))return "Impossible Sprint";
        if (check.startsWith("RangedReach"))     return "Ranged Reach";
        if (check.startsWith("NoWeb"))           return "No Web";
        if (check.startsWith("BoatFly"))         return "Boat Fly";
        if (check.startsWith("Jetpack"))         return "Jetpack";
        if (check.startsWith("CombatSim"))       return "Combat";
        if (check.startsWith("MaceDamage"))      return "Mace Cheat";
        if (check.startsWith("ElytraFlight"))    return "Elytra Flight";
        if (check.startsWith("TriggerBot"))      return "Trigger Bot";
        if (check.startsWith("Step"))             return "Step";
        if (check.startsWith("Spider"))          return "Spider";
        if (check.startsWith("Timer"))           return "Timer";

        if (check.startsWith("FastBreak"))       return "Fast Break";

        return check; // fallback — return raw name if not mapped
    }

    // ── Accessors ────────────────────────────────────────────────────────────

    public static AntiCheatPlugin getInstance() { return instance; }

    public BanManager       getBanManager()       { return banManager; }
    public ViolationManager getViolationManager() { return violationManager; }
    public WhitelistManager getWhitelistManager() { return whitelistManager; }
    public HistoryManager   getHistoryManager()   { return historyManager; }

    public FlyListener              getFlyListener()             { return flyListener; }
    public ReachListener            getReachListener()           { return reachListener; }
    public SpeedListener            getSpeedListener()           { return speedListener; }
    public AirPlaceListener         getAirPlaceListener()        { return airPlaceListener; }
    public InventoryAttackListener  getInventoryAttackListener() { return inventoryAttackListener; }
    public MiscCheatListener        getMiscCheatListener()       { return miscCheatListener; }
    public AntiKnockbackListener    getAntiKnockbackListener()   { return antiKnockbackListener; }
    public NoFallListener           getNoFallListener()          { return noFallListener; }
    public InventoryWalkListener    getInventoryWalkListener()   { return inventoryWalkListener; }
    public FastLadderListener       getFastLadderListener()      { return fastLadderListener; }
    public SnowWalkListener         getSnowWalkListener()        { return snowWalkListener; }
    public ScaffoldListener         getScaffoldListener()        { return scaffoldListener; }
    public ClickTpListener          getClickTpListener()         { return clickTpListener; }
    public VClipListener             getVClipListener()           { return vclipListener; }
    public CritListener              getCritListener()            { return critListener; }
    public ImpossibleSprintListener  getImpossibleSprintListener(){ return impossibleSprintListener; }

    public NoWebListener             getNoWebListener()           { return noWebListener; }
    public BoatFlyListener           getBoatFlyListener()         { return boatFlyListener; }
    public JetpackListener           getJetpackListener()         { return jetpackListener; }
    public CombatSimulationListener  getCombatSimulationListener() { return combatSimulationListener; }
    public AntiMaceDamageListener    getMaceDamageListener()      { return maceDamageListener; }
    public ElytraFlightListener      getElytraFlightListener()    { return elytraFlightListener; }
    public TriggerBotListener        getTriggerBotListener()      { return triggerBotListener; }
    public MovementSimulationListener getMoveSimListener()         { return moveSimListener; }
    public AntiTimerListener         getAntiTimerListener()       { return antiTimerListener; }

    public AntiFastBreakListener     getAntiFastBreakListener()   { return antiFastBreakListener; }

}
