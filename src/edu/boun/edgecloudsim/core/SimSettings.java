/*
 * Title:        EdgeCloudSim - Simulation Settings class
 * 
 * Description: 
 * SimSettings provides system wide simulation settings. It is a
 * singleton class and provides all necessary information to other modules.
 * If you need to use another simulation setting variable in your
 * config file, add related getter method in this class.
 *               
 * Licence:      GPL - http://www.gnu.org/copyleft/gpl.html
 * Copyright (c) 2017, Bogazici University, Istanbul, Turkey
 */

package edu.boun.edgecloudsim.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import edu.boun.edgecloudsim.utils.SimLogger;

/**
 * Singleton class providing system-wide simulation settings for EdgeCloudSim.
 * Loads configuration from properties and XML files and provides centralized
 * access to all simulation parameters including network settings, device
 * configurations, and orchestration policies.
 */
public class SimSettings {
	private static SimSettings instance = null;
	private Document edgeDevicesDoc = null;

	// ONAT: Changed from 10 to 0
	/** Simulation time when client activities begin (in seconds) */
	public static final double CLIENT_ACTIVITY_START_TIME = 0;

	/** Enumeration for different types of virtual machines in the simulation */
	public static enum VM_TYPES { MOBILE_VM, EDGE_VM, CLOUD_VM }

	/** Enumeration for different types of network delays in edge computing */
	public static enum NETWORK_DELAY_TYPES { WLAN_DELAY, MAN_DELAY, WAN_DELAY, GSM_DELAY, UAV_DELAY }

	/** Predefined component IDs for different simulation entities */
	public static final int CLOUD_DATACENTER_ID = 1000;
	public static final int MOBILE_DATACENTER_ID = 1001;
	public static final int EDGE_ORCHESTRATOR_ID = 1002;
	public static final int GENERIC_EDGE_DEVICE_ID = 1003;

	/** Delimiter used in output files for data separation */
	public static final String DELIMITER = ";";

	// Simulation timing parameters (converted from minutes in properties file)
	private double SIMULATION_TIME;
	private double WARM_UP_PERIOD;
	private double INTERVAL_TO_GET_VM_LOAD_LOG;
	private double INTERVAL_TO_GET_LOCATION_LOG;
	// ONAT: how often the UAV positions are logged - defaults to INTERVAL_TO_GET_LOCATION_LOG
	// (the users' interval), see uav_location_check_interval
	private double INTERVAL_TO_GET_UAV_LOCATION_LOG;
	private double INTERVAL_TO_GET_AP_DELAY_LOG;
	
	// Logging configuration parameters
	private boolean FILE_LOG_ENABLED;
	private boolean DEEP_FILE_LOG_ENABLED;

	// Mobile device configuration parameters
	private int MIN_NUM_OF_MOBILE_DEVICES;
	private int MAX_NUM_OF_MOBILE_DEVICES;
	private int MOBILE_DEVICE_COUNTER_SIZE;
	private int WLAN_RANGE;

	// Edge infrastructure configuration parameters
	private int NUM_OF_EDGE_DATACENTERS;
	private int NUM_OF_EDGE_HOSTS;
	private int NUM_OF_EDGE_VMS;
	private int NUM_OF_PLACE_TYPES;

	// Network delay and bandwidth parameters (converted from properties file units)
	private double WAN_PROPAGATION_DELAY;  // Wide Area Network delay (seconds)
	private double GSM_PROPAGATION_DELAY;  // GSM network delay (seconds)
	private double LAN_INTERNAL_DELAY;     // Local Area Network delay (seconds)
	private int BANDWITH_WLAN;             // WLAN bandwidth (Mbps)
	private int BANDWITH_MAN;              // Metropolitan Area Network bandwidth (Mbps)
	private int BANDWITH_WAN;              // Wide Area Network bandwidth (Mbps)
	private int BANDWITH_GSM;              // GSM network bandwidth (Mbps)
	// ONAT: inter-UAV link bandwidth (Mbps) - used for the DAG inter-layer data relay
	// delay (see NetworkModel.getInterLayerDelay()), not for device<->UAV traffic.
	private int BANDWITH_UAV;

	// Cloud infrastructure configuration parameters
	private int NUM_OF_HOST_ON_CLOUD_DATACENTER;
	private int NUM_OF_VM_ON_CLOUD_HOST;
	private int CORE_FOR_CLOUD_VM;         // CPU cores for cloud VMs
	private int MIPS_FOR_CLOUD_VM;         // Processing power (MIPS)
	private int RAM_FOR_CLOUD_VM;          // Memory allocation (MB)
	private int STORAGE_FOR_CLOUD_VM;     // Storage allocation (Bytes)

	// Edge VM resource configuration parameters
	private int CORE_FOR_VM;               // CPU cores for edge VMs
	private int MIPS_FOR_VM;               // Processing power (MIPS)
	private int RAM_FOR_VM;                // Memory allocation (MB)
	private int STORAGE_FOR_VM;           // Storage allocation (Bytes)

	// Simulation scenario and policy configuration
	private String[] SIMULATION_SCENARIOS;
	private String[] ORCHESTRATOR_POLICIES;
    private String[] UAV_MOBILITY_OPTIONS;
	// ONAT: service placement policies to compare in one run (e.g. tutorial17's
	// "SINGLE,ALL") - see getServicePlacementPolicies() and edge_server/uav/ServicePlacementPolicy.
	private String[] SERVICE_PLACEMENT_POLICIES;
	// ONAT: world-event knobs (tutorial19+), all defaulted to "off"/harmless so scenarios that
	// don't use events are unaffected - see isEventRequestsOnly()/isEventGatherEnabled()/
	// getEventGatherSpeed() and the service-aware UAV mobility window getters below.
	private boolean EVENT_REQUESTS_ONLY;
	private boolean EVENT_GATHER;
	private double EVENT_GATHER_SPEED;
	private double SERVICE_DEMAND_WINDOW;
	private double SERVICE_DEMAND_LOOKAHEAD;
	// ONAT: How often (seconds) a UAV re-evaluates/moves - see edge_server/uav/UAV.
	private double UAV_MOBILITY_INTERVAL;
	// ONAT: How often (seconds) a centralized controller decides new UAV targets - see
	// mobility/uav/CentralizedUAVMobility. Independent from UAV_MOBILITY_INTERVAL (used by
	// decentralized policies) so the two cadences can be tuned/compared separately.
	private double CENTRALIZED_CONTROLLER_INTERVAL;
	private String[] TASK_PARTITION_POLICIES;
	// ONAT: queue_ram values (MB) to compare in one run, each written as a policy name
	// "QUEUE_RAM_<MB>" (e.g. tutorial16's "QUEUE_RAM_700,QUEUE_RAM_2100") - see
	// getQueueRamPolicies()/setQueueRam(). Empty when the property isn't set.
	private String[] QUEUE_RAM_POLICIES;
	private String currentTaskPartitionPolicy;
	// ONAT: per-run override of every partitionable app's partition_count (e.g.
	// tutorial14's PARTITION_<N> policies) - see setPartitionCountOverride().
	private int currentPartitionCountOverride = -1;
	// ONAT: per-run override of every partitionable app's applications.xml
	// partition_strategy (e.g. tutorial15's FULL_LAYERED policy) - see
	// setTaskPartitionStrategyOverride(). Null/empty means "no override", i.e. fall
	// back to the app's own applications.xml partition_strategy value.
	private String currentTaskPartitionStrategyOverride = null;
	/** ONAT: a DAG partition_strategy value (see splitTaskPropertyIntoDagLayers in
	 * DefaultMobileDeviceManager) that splits a DAG task's total length/upload/download
	 * equally among its LAYERS first, then splits each layer's share equally again
	 * among that layer's own sub-tasks - unlike the default "EQUAL" strategy, which
	 * gives every sub-task in the whole DAG an identical share regardless of which
	 * layer it belongs to. */
	public static final String DAG_PARTITION_STRATEGY_LAYER_EQUAL = "LAYER_EQUAL";
	/** ONAT: a DAG partition_strategy value that uses the app's explicit
	 * dag_partition_weights (see isTaskDagPartitionWeighted()/getTaskDagPartitionWeights())
	 * instead of an even EQUAL/LAYER_EQUAL split - only meaningful (and only read) when
	 * selected as the active strategy/override; an app's dag_partition_weights tag has
	 * NO effect unless this strategy is actually selected, so e.g. tutorial15's "FULL"/
	 * "FULL_LAYERED" policies stay exactly as they were even if the app also defines
	 * dag_partition_weights for a separate "FULL_WEIGHTED" policy to use. */
	public static final String DAG_PARTITION_STRATEGY_WEIGHTED = "WEIGHTED";
	// ONAT: per-run override of the actual weight VALUES used by DAG_PARTITION_STRATEGY_
	// WEIGHTED - lets a policy name encode its own weights (e.g. tutorial15's
	// "FULL_(0.1,(0.4,0.4),0.1)", parsed by MainApp) instead of only ever reading an
	// app's applications.xml dag_partition_weights. Raw text (parsed lazily per task
	// type via getTaskPartitionWeightsOverride(), since validation needs that task
	// type's own dag_layers) - null means "no override", i.e. fall back to the app's
	// own dag_partition_weights. Same override-then-fallback convention as
	// currentTaskPartitionStrategyOverride/currentPartitionCountOverride.
	private String currentTaskPartitionWeightsOverride = null;
	private String MEETING_POINT_ASSIGNMENT_POLICY;

	// ONAT: SAR (Search & Rescue) team parameters (tutorial8). Defaulted to 0/empty
	// so scenarios that don't define these properties are unaffected.
	// ONAT: number of SAR members is not a fixed count - it's a percentage of the
	// current (swept) normal-user device count, see computeNumOfSarMembers().
	private double SAR_MEMBER_PERCENTAGE;
	private int SAR_TEAM_SIZE;
	private double SAR_ENTRY_TIME;
	private double SAR_MOVE_DURATION;
	private double SAR_STOP_DURATION;
	private double SAR_MOVE_SPEED;
	private String[] SAR_APPLICATION_NAMES;
	// ONAT: relative weight of a SAR member's position vs. a normal user's when UAV
	// policies (e.g. VORONOI) average/centroid users together. Defaults to 1.0 (no
	// priority difference) so tutorials that don't set this are unaffected.
	private double SAR_PRIORITY_FACTOR;

	// Geographic simulation boundaries
	private double NORTHERN_BOUND;
	private double EASTERN_BOUND;
	private double SOUTHERN_BOUND;
	private double WESTERN_BOUND;

	// Mobility model configuration - mean waiting time (minutes) for each place type
	private double[] mobilityLookUpTable;

	/** 
	 * Application task lookup table storing parameters for each application type defined in applications.xml
	 * Array indices represent different application characteristics:
	 * [0] Usage percentage (%)
	 * [1] Probability of selecting cloud (%)
	 * [2] Poisson mean arrival rate (seconds)
	 * [3] Active period duration (seconds)
	 * [4] Idle period duration (seconds)
	 * [5] Average data upload size (KB)
	 * [6] Average data download size (KB)
	 * [7] Average task length (MI - Million Instructions)
	 * [8] Required number of CPU cores
	 * [9] VM utilization on edge nodes (%)
	 * [10] VM utilization on cloud (%)
	 * [11] VM utilization on mobile devices (%)
	 * [12] Delay sensitivity factor [0-1]
	 */
	private double[][] taskLookUpTable = null;

	// Application type names corresponding to taskLookUpTable entries
	private String[] taskNames = null;
	private boolean[] taskPartitionable = null;
	private int[] taskPartitionCount = null;
	private String[] taskPartitionStrategy = null;

	/** ONAT: whether an application's partition structure is a DAG (layered, with
	 * inter-layer dependencies) instead of a flat/independent partition batch. */
	private boolean[] taskDagEnabled = null;
	/** ONAT: per-task-type DAG layer sizes, in dependency order - taskDagLayers[i][L]
	 * is the number of parallel sub-tasks in layer L of task type i's DAG; layer L only
	 * starts once every sub-task in layer L-1 has completed. null when taskDagEnabled[i]
	 * is false. */
	private int[][] taskDagLayers = null;
	/** ONAT: per-task-type explicit per-node partition weight fractions (see
	 * dag_partition_weights in applications.xml), in dependency order and matching
	 * taskDagLayers[i]'s per-layer node counts exactly - taskDagPartitionWeights[i][L][n]
	 * is the fraction of the WHOLE task's length/upload/download given to node n of
	 * layer L. null when the app doesn't define dag_partition_weights (falls back to
	 * getTaskPartitionStrategy()'s EQUAL/LAYER_EQUAL split instead). Every value across
	 * the whole DAG is validated (at parse time) to sum to 1.0 - see
	 * parseDagPartitionWeights()/DefaultMobileDeviceManager.splitTaskPropertyIntoDagLayersByWeight. */
	private double[][][] taskDagPartitionWeights = null;
	/** ONAT: per-app hard task-timeout (seconds, see task_timeout in applications.xml) -
	 * a task of this type still in flight this long after its own creation is
	 * force-cancelled (see DefaultMobileDeviceManager's TASK_TIMEOUT handling).
	 * Defaults to 0 (disabled) for apps that don't set it. */
	private double[] taskTimeout = null;
	/** ONAT: the service-capability index this app is identified by (applications.xml's
	 * optional service_index tag) - used to match a task's app against a UAV's declared
	 * service_capability list in edge_devices.xml (see UAV.canServeTaskType()). Defaults
	 * to the app's own 0-based position in applications.xml (the same value as
	 * Task.getTaskType()) when the tag is absent, so existing applications.xml files
	 * keep working unchanged. */
	private int[] taskServiceIndex = null;
	/** ONAT: per-app RAM (MB) a task of this app holds on a UAV for as long as it is queued
	 * or running there (applications.xml's optional queue_ram tag, see Task.getQueueRam()).
	 * Defaults to 0 (the app costs no RAM while queued). */
	private double[] taskQueueRam = null;
	/** ONAT: RAM (MB) a UAV spends to host a service, by service_index (applications.xml's
	 * optional service_ram tag) - one entry per distinct service_index, 0 when not set. All
	 * the apps sharing a service_index must declare the same value (checked at parse time). */
	private Map<Integer, Double> serviceRamByIndex = new HashMap<Integer, Double>();

	// ONAT: stream (DAG of applications/services) definitions parsed from streams.xml -
	// see parseStreamsXML(). All arrays are indexed by the stream's 0-based position in
	// the file and are empty (length 0) when no streams file was given, so every scenario
	// that predates streams sees zero streams. A stream's "task type" (the value
	// TaskProperty.getTaskType()/SimLogger use for it) is numOfApplications + its index,
	// i.e. streams are numbered right after the applications - see getStreamTaskType().
	private String[] streamNames = new String[0];
	private double[] streamUsagePercentage = new double[0];
	private double[] streamPoissonInterarrival = new double[0];
	private double[] streamActivePeriod = new double[0];
	private double[] streamIdlePeriod = new double[0];
	/** Per-stream timeout (seconds, streams.xml's task_timeout) - 0 (default) disables it. */
	private double[] streamTimeout = new double[0];
	/** streamNodeApplications[s][L][n] is the applications.xml index of the application
	 * that node n of layer L of stream s runs. */
	private int[][][] streamNodeApplications = new int[0][][];

	/** ONAT: per-edge-host service-capability restriction (edge_devices.xml's optional
	 * service_capability tag on a &lt;host&gt;) - each entry is the list of app
	 * service_index values (see taskServiceIndex above) that host's UAV is allowed to
	 * run, in the SAME global host ordering used when host objects are actually
	 * constructed (DefaultEdgeServerManager/SampleEdgeServerManager's hostIdCounter -
	 * both traverse datacenter-then-host in document order, incrementing a single
	 * counter, so index i here always corresponds to the host assigned id i). A null
	 * entry means that host is UNRESTRICTED (can run every app) - the default when the
	 * tag is absent, preserving the original "every UAV can run every task" behavior. */
	private List<int[]> edgeHostServiceCapability = null;

	/** ONAT: RAM (MB) of the VM every edge host runs (edge_devices.xml's &lt;ram&gt; of the host's
	 * first &lt;VM&gt;, the one UAV.getVm() returns - NOT the host's own &lt;ram&gt;), in the same
	 * global host ordering as edgeHostServiceCapability - index i is the VM of the host assigned
	 * id i. -1 for a host that declares no VM. */
	private List<Integer> edgeHostVmRam = null;

	/** ONAT: the UAV role a host plays (edge_devices.xml's optional &lt;role&gt; tag on a &lt;host&gt;:
	 * {@link #UAV_ROLE_SEARCHER} or {@link #UAV_ROLE_WORKER}), in the same global host ordering as
	 * edgeHostServiceCapability. A host without the tag is a worker, the only role there was
	 * before searchers existed. */
	private List<String> edgeHostRole = null;
	/** ONAT: the optional whole-number UAV properties of a host (edge_devices.xml's &lt;speed&gt; m/s,
	 * &lt;service_radius&gt; m, &lt;communication_radius&gt; m, &lt;sensing_radius&gt; m and &lt;altitude&gt; m
	 * tags on a &lt;host&gt;, see {@link #HOST_INTEGER_TAGS}): tag name -> value per host, in the same global
	 * host ordering as edgeHostServiceCapability. 0 = not set: the UAV keeps its default (see UAV). */
	private Map<String, List<Integer>> edgeHostIntegerTags = new HashMap<String, List<Integer>>();
	private static final List<String> HOST_INTEGER_TAGS =
			List.of("speed", "service_radius", "communication_radius", "sensing_radius", "altitude");

	/** ONAT: a UAV that serves the users' tasks (the default role). */
	public static final String UAV_ROLE_WORKER = "WORKER";
	/** ONAT: a UAV that only searches for events and informs the other UAVs about them: it runs no
	 * services and serves no users (see mobility/uav/SwarmUAVMobility). */
	public static final String UAV_ROLE_SEARCHER = "SEARCHER";

	// ONAT: the searcher UAVs' grid (see SwarmUAVMobility): the number of equal cells the map is
	// divided into, one searcher per cell, how far from the borders of its cell a searcher keeps its
	// circle (m), and the radius of that circle (m, 0 = the biggest one that fits the cell)
	private int SEARCHER_GRID_CELLS = 4;
	private double SEARCHER_BORDER_MARGIN = 10.0;
	private double SEARCHER_CIRCLE_RADIUS = 0.0;
	// ONAT: how the compute UAVs (every UAV that is not a searcher) move: NO or LOCAL_FORCE (see
	// SwarmUAVMobility). NO by default, so a scenario that does not set it keeps them still.
	private String COMPUTE_UAV_MOBILITY_POLICY = "NO";
	// ONAT: strength of the inverse-square repulsion between compute UAVs under LOCAL_FORCE, in metres at a
	// distance of 1 m (local_force_repulsion_gain) - the value of BasicUAVMobility's LOCAL_FORCE by default
	private double LOCAL_FORCE_REPULSION_GAIN = 20000.0;

	// ONAT: UAV link congestion (see UAVNetworkModel), all defaulted to "off" so a scenario that
	// does not set network_congestion is unaffected.
	private boolean NETWORK_CONGESTION = false;
	private double LINK_LOAD_WINDOW = 5.0;
	private double LINK_LOSS_MAX = 0.5;
	private double LINK_LOSS_EXPONENT = 2.0;

    /** ONAT:
     * Event tag for edge server movement. */
    public static final int EDGE_SERVER_MOVE = 9001;

	/**
	 * Private constructor for singleton pattern implementation.
	 * Initializes place type counter for mobility configuration.
	 */
	private SimSettings() {
		NUM_OF_PLACE_TYPES = 0;
		currentTaskPartitionPolicy = "FULL";
	}

	/**
	 * Gets the singleton instance of SimSettings.
	 * Creates a new instance if one doesn't already exist (lazy initialization).
	 * 
	 * @return The singleton SimSettings instance for global configuration access
	 */
	public static SimSettings getInstance() {
		if(instance == null) {
			instance = new SimSettings();
		}
		return instance;
	}

	/**
	 * Initializes simulation settings from configuration files.
	 * Loads properties from the main configuration file, edge device definitions,
	 * and application specifications to configure the simulation environment.
	 * 
	 * @param propertiesFile Path to the main simulation properties file
	 * @param edgeDevicesFile Path to the edge devices configuration XML file
	 * @param applicationsFile Path to the applications configuration XML file
	 * @return true if all configuration files loaded successfully, false otherwise
	 */
	public boolean initialize(String propertiesFile, String edgeDevicesFile, String applicationsFile){
		return initialize(propertiesFile, edgeDevicesFile, applicationsFile, null);
	}

	/**
	 * ONAT: same as above, plus the streams.xml file defining the streams (DAGs whose
	 * nodes are applications) that mobile devices may request instead of a plain
	 * application. It is parsed after applications.xml, since a stream's nodes refer to
	 * applications by name.
	 *
	 * @param streamsFile Path to the streams configuration XML file, or null for no streams
	 */
	public boolean initialize(String propertiesFile, String edgeDevicesFile, String applicationsFile, String streamsFile){
		boolean result = false;
		InputStream input = null;
		try {
			input = new FileInputStream(propertiesFile);

			// load a properties file
			Properties prop = new Properties();
			prop.load(input);

			SIMULATION_TIME = (double)60 * Double.parseDouble(prop.getProperty("simulation_time")); //seconds
			WARM_UP_PERIOD = (double)60 * Double.parseDouble(prop.getProperty("warm_up_period")); //seconds
			INTERVAL_TO_GET_VM_LOAD_LOG = (double)60 * Double.parseDouble(prop.getProperty("vm_load_check_interval")); //seconds
			INTERVAL_TO_GET_LOCATION_LOG = (double)60 * Double.parseDouble(prop.getProperty("location_check_interval")); //seconds
			INTERVAL_TO_GET_UAV_LOCATION_LOG = (double)60 * Double.parseDouble(prop.getProperty("uav_location_check_interval", prop.getProperty("location_check_interval"))); //seconds
			INTERVAL_TO_GET_AP_DELAY_LOG = (double)60 * Double.parseDouble(prop.getProperty("ap_delay_check_interval", "0")); //seconds		
			FILE_LOG_ENABLED = Boolean.parseBoolean(prop.getProperty("file_log_enabled"));
			DEEP_FILE_LOG_ENABLED = Boolean.parseBoolean(prop.getProperty("deep_file_log_enabled"));

			MIN_NUM_OF_MOBILE_DEVICES = Integer.parseInt(prop.getProperty("min_number_of_mobile_devices"));
			MAX_NUM_OF_MOBILE_DEVICES = Integer.parseInt(prop.getProperty("max_number_of_mobile_devices"));
			MOBILE_DEVICE_COUNTER_SIZE = Integer.parseInt(prop.getProperty("mobile_device_counter_size"));
			WLAN_RANGE = Integer.parseInt(prop.getProperty("wlan_range", "0"));

			WAN_PROPAGATION_DELAY = Double.parseDouble(prop.getProperty("wan_propagation_delay", "0"));
			GSM_PROPAGATION_DELAY = Double.parseDouble(prop.getProperty("gsm_propagation_delay", "0"));
			LAN_INTERNAL_DELAY = Double.parseDouble(prop.getProperty("lan_internal_delay", "0"));
			BANDWITH_WLAN = 1000 * Integer.parseInt(prop.getProperty("wlan_bandwidth"));
			BANDWITH_MAN = 1000 * Integer.parseInt(prop.getProperty("man_bandwidth", "0"));
			BANDWITH_WAN = 1000 * Integer.parseInt(prop.getProperty("wan_bandwidth", "0"));
			BANDWITH_GSM =  1000 * Integer.parseInt(prop.getProperty("gsm_bandwidth", "0"));
			BANDWITH_UAV = 1000 * Integer.parseInt(prop.getProperty("uav_bandwidth", "0"));

			NUM_OF_HOST_ON_CLOUD_DATACENTER = Integer.parseInt(prop.getProperty("number_of_host_on_cloud_datacenter"));
			NUM_OF_VM_ON_CLOUD_HOST = Integer.parseInt(prop.getProperty("number_of_vm_on_cloud_host"));
			CORE_FOR_CLOUD_VM = Integer.parseInt(prop.getProperty("core_for_cloud_vm"));
			MIPS_FOR_CLOUD_VM = Integer.parseInt(prop.getProperty("mips_for_cloud_vm"));
			RAM_FOR_CLOUD_VM = Integer.parseInt(prop.getProperty("ram_for_cloud_vm"));
			STORAGE_FOR_CLOUD_VM = Integer.parseInt(prop.getProperty("storage_for_cloud_vm"));

			RAM_FOR_VM = Integer.parseInt(prop.getProperty("ram_for_mobile_vm"));
			CORE_FOR_VM = Integer.parseInt(prop.getProperty("core_for_mobile_vm"));
			MIPS_FOR_VM = Integer.parseInt(prop.getProperty("mips_for_mobile_vm"));
			STORAGE_FOR_VM = Integer.parseInt(prop.getProperty("storage_for_mobile_vm"));

			ORCHESTRATOR_POLICIES = prop.getProperty("orchestrator_policies").split(",");

			SIMULATION_SCENARIOS = prop.getProperty("simulation_scenarios").split(",");

            UAV_MOBILITY_OPTIONS = prop.getProperty("uav_mobility_options").split(",");
			UAV_MOBILITY_INTERVAL = Double.parseDouble(prop.getProperty("uav_mobility_interval", "5.0")); //seconds
			// ONAT: falls back to UAV_MOBILITY_INTERVAL if not explicitly set, so tutorials that
			// don't use a centralized controller are unaffected.
			CENTRALIZED_CONTROLLER_INTERVAL = Double.parseDouble(prop.getProperty("centralized_controller_interval", String.valueOf(UAV_MOBILITY_INTERVAL))); //seconds
			// ONAT: paren-aware split (not a naive .split(",")) so a policy entry that
			// encodes its own weights (e.g. tutorial15's "FULL_(0.1,(0.4,0.4),0.1)") isn't
			// shredded by the commas inside it - see splitTopLevelCommaList().
			TASK_PARTITION_POLICIES = splitTopLevelCommaList(prop.getProperty("task_partition_policies", "FULL"))
					.toArray(new String[0]);

			// ONAT: only used by tutorials that compare several queue_ram values in one run
			// (tutorial16) - empty (no entries) when not set.
			QUEUE_RAM_POLICIES = splitTopLevelCommaList(prop.getProperty("queue_ram_policies", ""))
					.toArray(new String[0]);

			// ONAT: only used by tutorials that decide UAV service capabilities via a
			// placement policy (tutorial17+). Defaults to ALL (every UAV hosts every
			// service), i.e. the framework's original unrestricted behavior.
			SERVICE_PLACEMENT_POLICIES = splitTopLevelCommaList(prop.getProperty("service_placement_policies", "ALL"))
					.stream().map(String::trim).filter(policy -> !policy.isEmpty()).toArray(String[]::new);

			// ONAT: Policy used to assign mobile devices to a converging meeting area (ROUND_ROBIN or CLOSEST)
			MEETING_POINT_ASSIGNMENT_POLICY = prop.getProperty("meeting_point_assignment_policy", "ROUND_ROBIN").trim().toUpperCase();

			// ONAT: SAR (Search & Rescue) team parameters - only used by tutorial8+.
			// The member count is not read directly - it's derived from the swept
			// normal-user count via computeNumOfSarMembers(), see sar_member_percentage.
			SAR_MEMBER_PERCENTAGE = Double.parseDouble(prop.getProperty("sar_member_percentage", "0"));
			SAR_TEAM_SIZE = Integer.parseInt(prop.getProperty("sar_team_size", "5"));
			SAR_ENTRY_TIME = (double)60 * Double.parseDouble(prop.getProperty("sar_entry_time", "0")); //minutes -> seconds
			SAR_MOVE_DURATION = Double.parseDouble(prop.getProperty("sar_move_duration", "60")); //seconds
			SAR_STOP_DURATION = Double.parseDouble(prop.getProperty("sar_stop_duration", "90")); //seconds
			SAR_MOVE_SPEED = Double.parseDouble(prop.getProperty("sar_move_speed", "2.0")); //m/s
			String sarAppNamesProp = prop.getProperty("sar_application_names", "").trim();
			SAR_APPLICATION_NAMES = sarAppNamesProp.isEmpty() ? new String[0] : sarAppNamesProp.split(",");
			for (int i = 0; i < SAR_APPLICATION_NAMES.length; i++)
				SAR_APPLICATION_NAMES[i] = SAR_APPLICATION_NAMES[i].trim();
			SAR_PRIORITY_FACTOR = Double.parseDouble(prop.getProperty("sar_priority_factor", "1.0"));

			// ONAT: world events (tutorial19) - whether users send ONLY the event's request while
			// inside an event's radius (and nothing else), whether users walk to the events,
			// how fast, and the time window the service-aware UAV policies read the demand from.
			EVENT_REQUESTS_ONLY = Boolean.parseBoolean(prop.getProperty("event_requests_only", "false").trim());
			EVENT_GATHER = Boolean.parseBoolean(prop.getProperty("event_gather", "false").trim());
			EVENT_GATHER_SPEED = Double.parseDouble(prop.getProperty("event_gather_speed", "5.0").trim()); //m/s
			SERVICE_DEMAND_WINDOW = Double.parseDouble(prop.getProperty("service_demand_window", "60").trim()); //seconds
			SERVICE_DEMAND_LOOKAHEAD = Double.parseDouble(prop.getProperty("service_demand_lookahead", "0").trim()); //seconds

			// ONAT: searcher UAVs' grid (tutorial20+) - see SwarmUAVMobility
			SEARCHER_GRID_CELLS = Integer.parseInt(prop.getProperty("searcher_grid_cells", "4").trim());
			SEARCHER_BORDER_MARGIN = Double.parseDouble(prop.getProperty("searcher_border_margin", "10").trim()); //meters
			if (SEARCHER_BORDER_MARGIN < 0)
				throw new IllegalArgumentException("searcher_border_margin must not be negative, got " + SEARCHER_BORDER_MARGIN);
			SEARCHER_CIRCLE_RADIUS = Double.parseDouble(prop.getProperty("searcher_circle_radius", "0").trim()); //meters
			if (SEARCHER_CIRCLE_RADIUS < 0)
				throw new IllegalArgumentException("searcher_circle_radius must not be negative, got " + SEARCHER_CIRCLE_RADIUS);
			COMPUTE_UAV_MOBILITY_POLICY = prop.getProperty("compute_uav_mobility_policy", "NO").trim().toUpperCase();
			LOCAL_FORCE_REPULSION_GAIN = Double.parseDouble(prop.getProperty("local_force_repulsion_gain", "20000").trim());
			if (LOCAL_FORCE_REPULSION_GAIN < 0)
				throw new IllegalArgumentException("local_force_repulsion_gain must not be negative, got " + LOCAL_FORCE_REPULSION_GAIN);

			// ONAT: UAV link congestion - see getNetworkCongestion() and UAVNetworkModel
			String congestionMode = prop.getProperty("network_congestion", "OFF").trim().toUpperCase();
			if (!congestionMode.equals("OFF") && !congestionMode.equals("LOSS_PENALTY"))
				throw new IllegalArgumentException("network_congestion must be OFF or LOSS_PENALTY, got '" + congestionMode + "'");
			NETWORK_CONGESTION = congestionMode.equals("LOSS_PENALTY");
			LINK_LOAD_WINDOW = Double.parseDouble(prop.getProperty("link_load_window", "5").trim()); //seconds
			LINK_LOSS_MAX = Double.parseDouble(prop.getProperty("link_loss_max", "0.5").trim());
			LINK_LOSS_EXPONENT = Double.parseDouble(prop.getProperty("link_loss_exponent", "2").trim());
			if (LINK_LOAD_WINDOW <= 0)
				throw new IllegalArgumentException("link_load_window must be positive, got " + LINK_LOAD_WINDOW);
			if (LINK_LOSS_MAX < 0 || LINK_LOSS_MAX >= 1)
				throw new IllegalArgumentException("link_loss_max must be in [0, 1), got " + LINK_LOSS_MAX);
			if (LINK_LOSS_EXPONENT <= 0)
				throw new IllegalArgumentException("link_loss_exponent must be positive, got " + LINK_LOSS_EXPONENT);

			NORTHERN_BOUND = Double.parseDouble(prop.getProperty("northern_bound", "0"));
			SOUTHERN_BOUND = Double.parseDouble(prop.getProperty("southern_bound", "0"));
			EASTERN_BOUND = Double.parseDouble(prop.getProperty("eastern_bound", "0"));
			WESTERN_BOUND = Double.parseDouble(prop.getProperty("western_bound", "0"));

			//avg waiting time in a place (min)
			double place1_mean_waiting_time = Double.parseDouble(prop.getProperty("attractiveness_L1_mean_waiting_time"));
			double place2_mean_waiting_time = Double.parseDouble(prop.getProperty("attractiveness_L2_mean_waiting_time"));
			double place3_mean_waiting_time = Double.parseDouble(prop.getProperty("attractiveness_L3_mean_waiting_time"));

			//mean waiting time (minute)
			mobilityLookUpTable = new double[]{
					place1_mean_waiting_time, //ATTRACTIVENESS_L1
					place2_mean_waiting_time, //ATTRACTIVENESS_L2
					place3_mean_waiting_time  //ATTRACTIVENESS_L3
			};


		} catch (IOException ex) {
			ex.printStackTrace();
		} finally {
			if (input != null) {
				try {
					input.close();
					result = true;
				} catch (IOException e) {
					e.printStackTrace();
				}
			}
		}
		parseApplicationsXML(applicationsFile);
		parseStreamsXML(streamsFile);
		parseEdgeDevicesXML(edgeDevicesFile);

		return result;
	}

	/** ONAT: true if the UAV links (user-UAV and UAV-UAV) slow down when they are busy, see
	 * UAVNetworkModel (default_config.properties' network_congestion=LOSS_PENALTY). */
	public boolean getNetworkCongestion()
	{
		return NETWORK_CONGESTION;
	}

	/** ONAT: seconds of history over which a UAV link's load (busy fraction) is measured. */
	public double getLinkLoadWindow()
	{
		return LINK_LOAD_WINDOW;
	}

	/** ONAT: the packet loss probability of a link that is busy all the time, in [0, 1). */
	public double getLinkLossMax()
	{
		return LINK_LOSS_MAX;
	}

	/** ONAT: how fast the loss probability grows with the link's load: lossMax * load^exponent. */
	public double getLinkLossExponent()
	{
		return LINK_LOSS_EXPONENT;
	}

	/**
	 * returns the parsed XML document for edge_devices.xml
	 */
	public Document getEdgeDevicesDocument(){
		return edgeDevicesDoc;
	}


	/**
	 * returns simulation time (in seconds unit) from properties file
	 */
	public double getSimulationTime()
	{
		return SIMULATION_TIME;
	}

	/**
	 * returns warm up period (in seconds unit) from properties file
	 */
	public double getWarmUpPeriod()
	{
		return WARM_UP_PERIOD; 
	}

	/**
	 * returns VM utilization log collection interval (in seconds unit) from properties file
	 */
	public double getVmLoadLogInterval()
	{
		return INTERVAL_TO_GET_VM_LOAD_LOG; 
	}

	/**
	 * returns VM location log collection interval (in seconds unit) from properties file
	 */
	public double getLocationLogInterval()
	{
		return INTERVAL_TO_GET_LOCATION_LOG; 
	}

	/**
	 * ONAT: returns the UAV position log collection interval (in seconds unit) - the
	 * uav_location_check_interval of the properties file, or the users' location_check_interval
	 * when that is not set. 0 disables the UAV position log.
	 */
	public double getUavLocationLogInterval()
	{
		return INTERVAL_TO_GET_UAV_LOCATION_LOG;
	}

	/**
	 * returns VM location log collection interval (in seconds unit) from properties file
	 */
	public double getApDelayLogInterval()
	{
		return INTERVAL_TO_GET_AP_DELAY_LOG; 
	}

	/**
	 * returns deep statistics logging status from properties file
	 */
	public boolean getDeepFileLoggingEnabled()
	{
		return FILE_LOG_ENABLED && DEEP_FILE_LOG_ENABLED; 
	}

	/**
	 * returns deep statistics logging status from properties file
	 */
	public boolean getFileLoggingEnabled()
	{
		return FILE_LOG_ENABLED; 
	}

	/**
	 * returns WAN propagation delay (in second unit) from properties file
	 */
	public double getWanPropagationDelay()
	{
		return WAN_PROPAGATION_DELAY;
	}

	/**
	 * returns GSM propagation delay (in second unit) from properties file
	 */
	public double getGsmPropagationDelay()
	{
		return GSM_PROPAGATION_DELAY;
	}

	/**
	 * returns internal LAN propagation delay (in second unit) from properties file
	 */
	public double getInternalLanDelay()
	{
		return LAN_INTERNAL_DELAY;
	}

	/**
	 * returns WLAN bandwidth (in Mbps unit) from properties file
	 */
	public int getWlanBandwidth()
	{
		return BANDWITH_WLAN;
	}

	/**
	 * returns MAN bandwidth (in Mbps unit) from properties file
	 */
	public int getManBandwidth()
	{
		return BANDWITH_MAN;
	}

	/**
	 * returns WAN bandwidth (in Mbps unit) from properties file
	 */
	public int getWanBandwidth()
	{
		return BANDWITH_WAN; 
	}

	/**
	 * returns GSM bandwidth (in Mbps unit) from properties file
	 */
	public int getGsmBandwidth()
	{
		return BANDWITH_GSM;
	}

	/**
	 * returns inter-UAV bandwidth (in Mbps unit) from properties file - used for the
	 * DAG inter-layer data relay delay, not for device&lt;-&gt;UAV traffic.
	 */
	public int getUavBandwidth()
	{
		return BANDWITH_UAV;
	}

	/**
	 * returns the minimum number of the mobile devices used in the simulation
	 */
	public int getMinNumOfMobileDev()
	{
		return MIN_NUM_OF_MOBILE_DEVICES;
	}

	/**
	 * returns the maximum number of the mobile devices used in the simulation
	 */
	public int getMaxNumOfMobileDev()
	{
		return MAX_NUM_OF_MOBILE_DEVICES;
	}

	/**
	 * returns the number of increase on mobile devices
	 * while iterating from min to max mobile device
	 */
	public int getMobileDevCounterSize()
	{
		return MOBILE_DEVICE_COUNTER_SIZE;
	}

	/**
	 * returns edge device range in meter
	 */
	public int getWlanRange()
	{
		return WLAN_RANGE;
	}

	/**
	 * returns the number of edge datacenters
	 */
	public int getNumOfEdgeDatacenters()
	{
		return NUM_OF_EDGE_DATACENTERS;
	}

	/**
	 * returns the number of edge hosts running on the datacenters
	 */
	public int getNumOfEdgeHosts()
	{
		return NUM_OF_EDGE_HOSTS;
	}

	/**
	 * returns the number of edge VMs running on the hosts
	 */
	public int getNumOfEdgeVMs()
	{
		return NUM_OF_EDGE_VMS;
	}

	/**
	 * returns the number of different place types
	 */
	public int getNumOfPlaceTypes()
	{
		return NUM_OF_PLACE_TYPES;
	}

	/**
	 * returns the number of cloud datacenters
	 */
	public int getNumOfCloudHost()
	{
		return NUM_OF_HOST_ON_CLOUD_DATACENTER;
	}

	/**
	 * returns the number of cloud VMs per Host
	 */
	public int getNumOfCloudVMsPerHost()
	{
		return NUM_OF_VM_ON_CLOUD_HOST;
	}

	/**
	 * returns the total number of cloud VMs
	 */
	public int getNumOfCloudVMs()
	{
		return NUM_OF_VM_ON_CLOUD_HOST * NUM_OF_HOST_ON_CLOUD_DATACENTER;
	}

	/**
	 * returns the number of cores for cloud VMs
	 */
	public int getCoreForCloudVM()
	{
		return CORE_FOR_CLOUD_VM;
	}

	/**
	 * returns MIPS of the central cloud VMs
	 */
	public int getMipsForCloudVM()
	{
		return MIPS_FOR_CLOUD_VM;
	}

	/**
	 * returns RAM of the central cloud VMs
	 */
	public int getRamForCloudVM()
	{
		return RAM_FOR_CLOUD_VM;
	}

	/**
	 * Returns storage capacity of the central cloud VMs.
	 * 
	 * @return Storage allocation for cloud VMs in bytes
	 */
	public int getStorageForCloudVM()
	{
		return STORAGE_FOR_CLOUD_VM;
	}

	/**
	 * returns RAM of the mobile (processing unit) VMs
	 */
	public int getRamForMobileVM()
	{
		return RAM_FOR_VM;
	}

	/**
	 * returns the number of cores for mobile VMs
	 */
	public int getCoreForMobileVM()
	{
		return CORE_FOR_VM;
	}

	/**
	 * returns MIPS of the mobile (processing unit) VMs
	 */
	public int getMipsForMobileVM()
	{
		return MIPS_FOR_VM;
	}

	/**
	 * Returns storage capacity of the mobile (processing unit) VMs.
	 * 
	 * @return Storage allocation for mobile VMs in bytes
	 */
	public int getStorageForMobileVM()
	{
		return STORAGE_FOR_VM;
	}

	/**
	 * returns simulation screnarios as string
	 */
	public String[] getSimulationScenarios()
	{
		return SIMULATION_SCENARIOS;
	}

	/**
	 * returns orchestrator policies as string
	 */
	public String[] getOrchestratorPolicies()
	{
		return ORCHESTRATOR_POLICIES;
	}

    /**
     * returns orchestrator policies as string
     */
    public String[] getUAVMobilityOptions()
    {
        return UAV_MOBILITY_OPTIONS;
    }

    /**
     * returns the service placement policies (e.g. SINGLE, ALL) that decide which
     * services each UAV hosts - see edge_server/uav/ServicePlacementPolicy
     */
    public String[] getServicePlacementPolicies()
    {
        return SERVICE_PLACEMENT_POLICIES;
    }

    /**
     * ONAT: true if users send requests ONLY while inside an active world event's radius, and
     * then only that event's request (see event_requests_only in default_config.properties).
     * False (the default): users keep their normal requests and events add to them.
     */
    public boolean isEventRequestsOnly()
    {
        return EVENT_REQUESTS_ONLY;
    }

    /** ONAT: true if users near an active world event walk to it (event_gather). */
    public boolean isEventGatherEnabled()
    {
        return EVENT_GATHER;
    }

    /** ONAT: speed (m/s) of a user walking to / returning from a world event (event_gather_speed). */
    public double getEventGatherSpeed()
    {
        return EVENT_GATHER_SPEED;
    }

    /** ONAT: how far back (seconds) the service-aware UAV policies look for requests
     * (service_demand_window, default 60) - see mobility/uav/ServiceDemandTracker. */
    public double getServiceDemandWindow()
    {
        return SERVICE_DEMAND_WINDOW;
    }

    /** ONAT: how far ahead (seconds) the service-aware UAV policies also read the pre-generated
     * requests (service_demand_lookahead, default 0 = only requests already made). */
    public double getServiceDemandLookahead()
    {
        return SERVICE_DEMAND_LOOKAHEAD;
    }

    /**
     * returns how often (seconds) a UAV re-evaluates/moves
     */
    public double getUavMobilityInterval()
    {
        return UAV_MOBILITY_INTERVAL;
    }

    /**
     * returns how often (seconds) a centralized controller decides new UAV targets
     */
    public double getCentralizedControllerInterval()
    {
        return CENTRALIZED_CONTROLLER_INTERVAL;
    }

    /** ONAT: the number of equal cells the map is divided into for the searcher UAVs, one searcher
     * per cell (searcher_grid_cells, default 4) - see mobility/uav/SwarmUAVMobility. */
    public int getSearcherGridCells()
    {
        return SEARCHER_GRID_CELLS;
    }

    /** ONAT: how far (m) a searcher UAV keeps its circle from the borders of its cell
     * (searcher_border_margin, default 10): next to the borders it shares with its neighbours, which it
     * passes there, and - for the biggest circle - from the others too. */
    public double getSearcherBorderMargin()
    {
        return SEARCHER_BORDER_MARGIN;
    }

    /** ONAT: the radius (m) of the circle of every searcher UAV (searcher_circle_radius), or 0 (the
     * default) for the biggest circle that fits its cell. */
    public double getSearcherCircleRadius()
    {
        return SEARCHER_CIRCLE_RADIUS;
    }

    /** ONAT: how the compute UAVs move (compute_uav_mobility_policy: NO, the default, or LOCAL_FORCE) -
     * see mobility/uav/SwarmUAVMobility. */
    public String getComputeUavMobilityPolicy()
    {
        return COMPUTE_UAV_MOBILITY_POLICY;
    }

    /** ONAT: the strength of the inverse-square repulsion between compute UAVs under LOCAL_FORCE, in metres
     * at a distance of 1 m (local_force_repulsion_gain, default 20000, BasicUAVMobility's value) - see
     * mobility/uav/LocalForcePolicy. */
    public double getLocalForceRepulsionGain()
    {
        return LOCAL_FORCE_REPULSION_GAIN;
    }

    /**
     * returns the policy used to assign mobile devices to a converging meeting area
     * (ROUND_ROBIN or CLOSEST)
     */
    public String getMeetingPointAssignmentPolicy()
    {
        return MEETING_POINT_ASSIGNMENT_POLICY;
    }

    /**
     * ONAT: computes the number of SAR team members for a given normal-user device
     * count (tutorial8+ only, in addition to the swept normal-user population).
     * The result is rounded to the nearest whole number of sar_team_size teams so
     * SAR members always form complete teams.
     */
    public int computeNumOfSarMembers(int numOfNormalUsers)
    {
        if (SAR_TEAM_SIZE <= 0)
            return 0;
        int rawCount = (int) Math.round(numOfNormalUsers * SAR_MEMBER_PERCENTAGE);
        int numOfTeams = (int) Math.round((double) rawCount / SAR_TEAM_SIZE);
        return numOfTeams * SAR_TEAM_SIZE;
    }

    /** ONAT: configured SAR-member percentage (fraction of the normal-user count, e.g. 0.10 = 10%) */
    public double getSarMemberPercentage()
    {
        return SAR_MEMBER_PERCENTAGE;
    }

    /** ONAT: number of SAR members that move together as a fixed team */
    public int getSarTeamSize()
    {
        return SAR_TEAM_SIZE;
    }

    /** ONAT: simulation time (in seconds) at which SAR teams enter the scenario */
    public double getSarEntryTime()
    {
        return SAR_ENTRY_TIME;
    }

    /** ONAT: duration (in seconds) of the SAR team's random-walk "move" phase */
    public double getSarMoveDuration()
    {
        return SAR_MOVE_DURATION;
    }

    /** ONAT: duration (in seconds) of the SAR team's stationary "stop" phase */
    public double getSarStopDuration()
    {
        return SAR_STOP_DURATION;
    }

    /** ONAT: SAR team movement speed (m/s) during the move phase */
    public double getSarMoveSpeed()
    {
        return SAR_MOVE_SPEED;
    }

    /** ONAT: application names (as defined in applications.xml) reserved for SAR members */
    public String[] getSarApplicationNames()
    {
        return SAR_APPLICATION_NAMES;
    }

    /** ONAT: relative weight of a SAR member's position vs. a normal user's in UAV coverage policies (e.g. VORONOI) */
    public double getSarPriorityFactor()
    {
        return SAR_PRIORITY_FACTOR;
    }

	public String[] getTaskPartitionPolicies()
	{
		return TASK_PARTITION_POLICIES;
	}

	/** ONAT: the "QUEUE_RAM_<MB>" entries of queue_ram_policies (empty if unset). */
	public String[] getQueueRamPolicies()
	{
		return QUEUE_RAM_POLICIES;
	}

	/**
	 * ONAT: overwrites queue_ram of EVERY application with the given number of MB, replacing
	 * applications.xml's value. It is read live (Task.getQueueRam() via getTaskQueueRam()), so a
	 * caller that compares several values in one process (tutorial16's MainApp) simply calls this
	 * before starting each run.
	 */
	public void setQueueRam(double megabytes)
	{
		for(int i=0; i<taskQueueRam.length; i++)
			taskQueueRam[i] = megabytes;
	}

	public void setTaskPartitionPolicy(String taskPartitionPolicy)
	{
		if(taskPartitionPolicy == null || taskPartitionPolicy.trim().isEmpty())
			currentTaskPartitionPolicy = "FULL";
		else
			currentTaskPartitionPolicy = taskPartitionPolicy.trim().toUpperCase();
	}

	public String getTaskPartitionPolicy()
	{
		return currentTaskPartitionPolicy;
	}

	/** ONAT: overrides every partitionable app's applications.xml partition_count for
	 * the current run; pass <= 0 to clear the override and fall back to applications.xml. */
	public void setPartitionCountOverride(int partitionCount)
	{
		currentPartitionCountOverride = partitionCount;
	}

	/** ONAT: true if a PARTITION_<N> policy is forcing a specific child count this run
	 * (see setPartitionCountOverride()). Used by DefaultMobileDeviceManager to force a
	 * DAG task into a flat N-way split (bypassing its dag_layers structure entirely) so
	 * a layered DAG run ("FULL") can be compared against a flat baseline of the same
	 * (or a different) child count, not just NO/FULL. */
	public boolean isPartitionCountOverrideActive()
	{
		return currentPartitionCountOverride > 0;
	}

	/** ONAT: configured hard task-timeout (seconds) for this task type - see
	 * task_timeout in applications.xml. */
	public double getTaskTimeout(int taskType)
	{
		return taskTimeout[taskType];
	}

	/** ONAT: true if this task type's task_timeout is set to a positive value - see
	 * DefaultMobileDeviceManager's TASK_TIMEOUT handling. */
	public boolean isTaskTimeoutEnabled(int taskType)
	{
		return taskTimeout[taskType] > 0;
	}

	/** ONAT: overrides every partitionable app's applications.xml partition_strategy for
	 * the current run (e.g. tutorial15's FULL_LAYERED policy -> DAG_PARTITION_STRATEGY_
	 * LAYER_EQUAL); pass null/empty to clear the override and fall back to the app's own
	 * applications.xml value. */
	public void setTaskPartitionStrategyOverride(String partitionStrategy)
	{
		currentTaskPartitionStrategyOverride = (partitionStrategy == null || partitionStrategy.trim().isEmpty())
				? null : partitionStrategy.trim().toUpperCase();
	}

	/** ONAT: overrides the WEIGHT VALUES used by DAG_PARTITION_STRATEGY_WEIGHTED for the
	 * current run (e.g. tutorial15's "FULL_(0.1,(0.4,0.4),0.1)" policy), instead of
	 * reading the app's own applications.xml dag_partition_weights - same syntax as that
	 * tag (see parseDagPartitionWeights()). Pass null/empty to clear the override and
	 * fall back to the app's own dag_partition_weights. Validated EAGERLY here (against
	 * every DAG-enabled task type) rather than lazily on first use, so a malformed
	 * override (wrong layer/node count, bad sum) fails immediately when a sweep entry
	 * sets it (e.g. right at the top of MainApp's sweep loop) instead of only once a DAG
	 * task happens to be submitted deep into a run. */
	public void setTaskPartitionWeightsOverride(String weightsText)
	{
		currentTaskPartitionWeightsOverride = (weightsText == null || weightsText.trim().isEmpty())
				? null : weightsText.trim();
		if (currentTaskPartitionWeightsOverride != null) {
			for (int t = 0; t < taskDagEnabled.length; t++) {
				if (taskDagEnabled[t])
					parseDagPartitionWeights("<partition-weights override>", currentTaskPartitionWeightsOverride, taskDagLayers[t]);
			}
		}
	}

	/** ONAT: true if a per-run weights override (see setTaskPartitionWeightsOverride())
	 * is currently active. */
	public boolean isTaskPartitionWeightsOverrideActive()
	{
		return currentTaskPartitionWeightsOverride != null;
	}

	/** ONAT: parses/validates the active weights override (see
	 * setTaskPartitionWeightsOverride()) against taskType's own dag_layers - same
	 * validation as applications.xml's dag_partition_weights (layer/node counts must
	 * match, every value positive, whole-DAG sum 1.0). Only valid when
	 * isTaskPartitionWeightsOverrideActive() is true. */
	public double[][] getTaskPartitionWeightsOverride(int taskType)
	{
		return parseDagPartitionWeights("<partition-weights override>", currentTaskPartitionWeightsOverride,
				taskDagLayers[taskType]);
	}

	public double getNorthernBound() {
		return NORTHERN_BOUND;
	}

	public double getEasternBound() {
		return EASTERN_BOUND;
	}

	public double getSouthernBound() {
		return SOUTHERN_BOUND;
	}

	public double getWesternBound() {
		return WESTERN_BOUND;
	}

	/**
	 * Returns mobility characteristics lookup table.
	 * Contains mean waiting time (in minutes) for each place type in the mobility model.
	 * 
	 * @return Array of waiting times indexed by place type
	 */ 
	public double[] getMobilityLookUpTable()
	{
		return mobilityLookUpTable;
	}

	/**
	 * Returns application characteristics lookup table containing all task parameters.
	 * Each row represents an application type with the following characteristics:
	 * [0] Usage percentage (%)
	 * [1] Probability of selecting cloud (%)
	 * [2] Poisson mean arrival rate (seconds)
	 * [3] Active period duration (seconds)
	 * [4] Idle period duration (seconds)
	 * [5] Average data upload size (KB)
	 * [6] Average data download size (KB)
	 * [7] Average task length (Million Instructions)
	 * [8] Required number of CPU cores
	 * [9] VM utilization on edge nodes (%)
	 * [10] VM utilization on cloud (%)
	 * [11] VM utilization on mobile devices (%)
	 * [12] Delay sensitivity factor [0-1]
	 * [13] Maximum delay requirement (seconds)
	 * 
	 * @return Two-dimensional array containing task characteristics for all application types
	 */ 
	public double[][] getTaskLookUpTable()
	{
		return taskLookUpTable;
	}

	/**
	 * Returns task properties for a specific application type by name.
	 * Searches through the task names array to find matching application.
	 * 
	 * @param taskName Name of the application type to retrieve properties for
	 * @return Array of task characteristics, or null if taskName not found
	 */
	public double[] getTaskProperties(String taskName) {
		double[] result = null;
		int index = -1;
		for (int i=0;i<taskNames.length;i++) {
			if (taskNames[i].equals(taskName)) {
				index = i;
				break;
			}
		}

		if(index >= 0 && index < taskLookUpTable.length)
			result = taskLookUpTable[index];

		return result;
	}

	/**
	 * Returns the application name for a given task type index. ONAT: a stream's task
	 * type (see getStreamTaskType()) resolves to the stream's name.
	 * 
	 * @param taskType Index of the task type in the lookup table
	 * @return Name of the application (or stream) type
	 */
	public String getTaskName(int taskType)
	{
		if(isStreamTaskType(taskType))
			return streamNames[getStreamIndex(taskType)];
		return taskNames[taskType];
	}

	/** ONAT: number of applications defined in applications.xml. */
	public int getNumOfApplications()
	{
		return taskNames.length;
	}

	/** ONAT: number of streams defined in streams.xml (0 when no streams file was given). */
	public int getNumOfStreams()
	{
		return streamNames.length;
	}

	/** ONAT: number of distinct task types a request can have - every application followed
	 * by every stream (see getStreamTaskType()). This, not getTaskLookUpTable().length, is
	 * the size to use for any per-task-type statistics that should also cover streams. */
	public int getNumOfTaskTypes()
	{
		return taskNames.length + streamNames.length;
	}

	/** ONAT: true if this task type is a stream rather than a plain application. */
	public boolean isStreamTaskType(int taskType)
	{
		return taskType >= taskNames.length;
	}

	/** ONAT: the task type a stream request carries (TaskProperty.getTaskType(), SimLogger) -
	 * streams are numbered right after the applications. */
	public int getStreamTaskType(int streamIndex)
	{
		return taskNames.length + streamIndex;
	}

	/** ONAT: the 0-based position in streams.xml of a stream task type (see isStreamTaskType()). */
	public int getStreamIndex(int streamTaskType)
	{
		return streamTaskType - taskNames.length;
	}

	/** ONAT: false if this task type's usage_percentage is 0, i.e. no device is ever assigned
	 * it as its own request type (an application with 0 can still be a node of a stream). */
	public boolean isTaskTypeUsed(int taskType)
	{
		if(isStreamTaskType(taskType))
			return streamUsagePercentage[getStreamIndex(taskType)] != 0;
		return taskLookUpTable[taskType][0] != 0;
	}

	public String getStreamName(int streamIndex)
	{
		return streamNames[streamIndex];
	}

	/** ONAT: the task type of the application or stream with this name (applications are
	 * looked up first, names are unique across both), or -1 if there is none. */
	public int getTaskTypeByName(String name)
	{
		for (int i = 0; i < taskNames.length; i++) {
			if(taskNames[i].equals(name))
				return i;
		}
		for (int i = 0; i < streamNames.length; i++) {
			if(streamNames[i].equals(name))
				return getStreamTaskType(i);
		}
		return -1;
	}

	/** ONAT: every distinct applications.xml service_index (see getTaskServiceIndex()), in the
	 * order of first appearance - i.e. the services a UAV can host. */
	public int[] getDistinctServiceIndices()
	{
		LinkedHashSet<Integer> services = new LinkedHashSet<Integer>();
		for (int i = 0; i < taskNames.length; i++) {
			services.add(taskServiceIndex[i]);
		}
		int[] result = new int[services.size()];
		int next = 0;
		for (int service : services) {
			result[next++] = service;
		}
		return result;
	}

	/**
	 * ONAT: the services a request of this task type needs: the application's own service_index,
	 * or - for a stream - one entry per node (so a service used by two nodes appears twice),
	 * in dependency order.
	 */
	public int[] getServiceIndicesOfTaskType(int taskType)
	{
		if(!isStreamTaskType(taskType))
			return new int[] { taskServiceIndex[taskType] };

		int[][] layers = streamNodeApplications[getStreamIndex(taskType)];
		int nodeCount = 0;
		for (int[] layer : layers) {
			nodeCount += layer.length;
		}
		int[] result = new int[nodeCount];
		int next = 0;
		for (int[] layer : layers) {
			for (int application : layer) {
				result[next++] = taskServiceIndex[application];
			}
		}
		return result;
	}

	/** ONAT: share (%) of devices whose request type is this stream, alongside the
	 * applications' own usage_percentage values - see applications' column 0 in getTaskLookUpTable(). */
	public double getStreamUsagePercentage(int streamIndex)
	{
		return streamUsagePercentage[streamIndex];
	}

	/** ONAT: mean inter-arrival time (seconds) of this stream's requests while a device is active. */
	public double getStreamPoissonInterarrival(int streamIndex)
	{
		return streamPoissonInterarrival[streamIndex];
	}

	public double getStreamActivePeriod(int streamIndex)
	{
		return streamActivePeriod[streamIndex];
	}

	public double getStreamIdlePeriod(int streamIndex)
	{
		return streamIdlePeriod[streamIndex];
	}

	/** ONAT: the stream's own timeout (seconds) - the applications it runs never contribute
	 * theirs while they are nodes of a stream. 0 means disabled. */
	public double getStreamTimeout(int streamIndex)
	{
		return streamTimeout[streamIndex];
	}

	public boolean isStreamTimeoutEnabled(int streamIndex)
	{
		return streamTimeout[streamIndex] > 0;
	}

	/** ONAT: the stream's DAG in dependency order - result[L][n] is the applications.xml
	 * index of the application node n of layer L runs. Layer L only starts once every node
	 * of layer L-1 has completed; the nodes within a layer run in parallel. */
	public int[][] getStreamNodeApplications(int streamIndex)
	{
		return streamNodeApplications[streamIndex];
	}

	/** ONAT: the service-capability index this task's app is identified by (see
	 * taskServiceIndex) - compared against a UAV's edge_devices.xml service_capability
	 * list by UAVEdgeOrchestrator/UAV.canServeTaskType() to decide whether that UAV is
	 * allowed to run this task at all. */
	public int getTaskServiceIndex(int taskType)
	{
		return taskServiceIndex[taskType];
	}

	/**
	 * ONAT: the service-capability list (app service_index values, see
	 * getTaskServiceIndex()) declared for the edge host with the given id in
	 * edge_devices.xml, in the same global host ordering used when host objects are
	 * constructed - null/empty means that host is UNRESTRICTED and can run every app
	 * (the default when edge_devices.xml doesn't set service_capability for it).
	 */
	public int[] getHostServiceCapability(int hostId) {
		if (edgeHostServiceCapability == null || hostId < 0 || hostId >= edgeHostServiceCapability.size())
			return null;
		return edgeHostServiceCapability.get(hostId);
	}

	/**
	 * ONAT: the role (UAV_ROLE_WORKER or UAV_ROLE_SEARCHER) of the edge host with the given id, as
	 * declared by edge_devices.xml's &lt;role&gt; tag, in the same global host ordering as
	 * getHostServiceCapability(). A host without the tag, or an unknown one, is a worker.
	 */
	public String getHostRole(int hostId) {
		if (edgeHostRole == null || hostId < 0 || hostId >= edgeHostRole.size())
			return UAV_ROLE_WORKER;
		return edgeHostRole.get(hostId);
	}

	/**
	 * ONAT: the value of an optional whole-number tag (one of HOST_INTEGER_TAGS) of the edge host with
	 * the given id (same ordering as getHostServiceCapability()), or 0 when the host sets none.
	 */
	private int getHostInteger(String tag, int hostId) {
		List<Integer> values = edgeHostIntegerTags.get(tag);
		if (values == null || hostId < 0 || hostId >= values.size())
			return 0;
		return values.get(hostId);
	}

	/** ONAT: the speed (m/s) edge_devices.xml's &lt;speed&gt; tag gives the UAV of this host, 0 if none (the UAV keeps its default). */
	public int getHostSpeed(int hostId) {
		return getHostInteger("speed", hostId);
	}

	/** ONAT: the service radius (m) - how far the UAV reaches a user - of edge_devices.xml's &lt;service_radius&gt; tag, 0 if none. */
	public int getHostServiceRadius(int hostId) {
		return getHostInteger("service_radius", hostId);
	}

	/** ONAT: the communication radius (m) - how far the UAV reaches another UAV - of edge_devices.xml's
	 * &lt;communication_radius&gt; tag, 0 if none (the UAV then communicates as far as it serves users). */
	public int getHostCommunicationRadius(int hostId) {
		return getHostInteger("communication_radius", hostId);
	}

	/** ONAT: the sensing radius (m) - how far the UAV detects events - of edge_devices.xml's
	 * &lt;sensing_radius&gt; tag, 0 if none (the UAV senses nothing). */
	public int getHostSensingRadius(int hostId) {
		return getHostInteger("sensing_radius", hostId);
	}

	/** ONAT: the flight altitude (m) of edge_devices.xml's &lt;altitude&gt; tag, 0 if none. Informational:
	 * every radius is a distance on the map, so the altitude takes part in no distance. */
	public int getHostAltitude(int hostId) {
		return getHostInteger("altitude", hostId);
	}

	/**
	 * ONAT: the RAM (MB) a task of this type holds on a UAV while it is queued or running
	 * there, before any partition scaling (see Task.getQueueRam()). 0 when the app doesn't
	 * set queue_ram.
	 */
	public double getTaskQueueRam(int taskType)
	{
		return taskQueueRam[taskType];
	}

	/** ONAT: the RAM (MB) a UAV spends to host this service - 0 for a service no app declares
	 * service_ram for (or that no app has at all). */
	public double getServiceRam(int serviceIndex)
	{
		return serviceRamByIndex.getOrDefault(serviceIndex, 0.0);
	}

	/**
	 * ONAT: the RAM (MB) a UAV spends to host the given services (each distinct service
	 * counted once). A null/empty list is an unrestricted UAV (see
	 * UAV.canServeTaskType()), which can run every service and is charged for all of them.
	 */
	public double getServicesRam(int[] serviceIndices)
	{
		int[] services = (serviceIndices == null || serviceIndices.length == 0)
				? getDistinctServiceIndices() : serviceIndices;
		LinkedHashSet<Integer> distinct = new LinkedHashSet<Integer>();
		for (int service : services) {
			distinct.add(service);
		}
		double total = 0;
		for (int service : distinct) {
			total += getServiceRam(service);
		}
		return total;
	}

	/**
	 * ONAT: the RAM (MB) of the VM that the edge host with the given id runs, as declared in
	 * edge_devices.xml (the first &lt;VM&gt;'s &lt;ram&gt; - the VM of a UAV, see UAV.getVm()), in
	 * the same global host ordering used when host objects are constructed. This is the RAM
	 * every UAV RAM check works with, never the host's own &lt;ram&gt;. -1 for an unknown host or
	 * one that declares no VM.
	 */
	public int getVmRamOfEdgeHost(int hostId) {
		if (edgeHostVmRam == null || hostId < 0 || hostId >= edgeHostVmRam.size())
			return -1;
		return edgeHostVmRam.get(hostId);
	}

	public boolean isTaskPartitionable(int taskType)
	{
		if("NO".equals(currentTaskPartitionPolicy))
			return false;
		// ONAT: an active partition-count override (e.g. tutorial14's PARTITION_<N>
		// policies) means partitioning was explicitly requested for this run - force it
		// regardless of applications.xml's own partitionable flag.
		if(currentPartitionCountOverride > 0)
			return true;
		return taskPartitionable[taskType];
	}

	public int getTaskPartitionCount(int taskType)
	{
		if(currentPartitionCountOverride > 0)
			return currentPartitionCountOverride;
		return taskPartitionCount[taskType];
	}

	/** ONAT: the app's DAG split strategy for the current run - an active override (see
	 * setTaskPartitionStrategyOverride()) takes precedence over applications.xml's own
	 * partition_strategy value, same override-then-fallback convention as
	 * getTaskPartitionCount()'s partition-count override. */
	public String getTaskPartitionStrategy(int taskType)
	{
		if(currentTaskPartitionStrategyOverride != null)
			return currentTaskPartitionStrategyOverride;
		return taskPartitionStrategy[taskType];
	}

	/** ONAT: true if this task type's partition structure is a DAG (layered, with
	 * inter-layer dependencies) rather than a flat/independent partition batch. A DAG
	 * task is always partitionable (see parseApplicationsXML), so this is only
	 * meaningful when isTaskPartitionable(taskType) is also true. */
	public boolean isTaskDag(int taskType)
	{
		return taskDagEnabled[taskType];
	}

	/** ONAT: per-layer parallel sub-task counts for this task type's DAG, in dependency
	 * order (layer 0 first). Only valid when isTaskDag(taskType) is true. */
	public int[] getTaskDagLayers(int taskType)
	{
		return taskDagLayers[taskType];
	}

	/** ONAT: true if this task type's DAG defines explicit per-node partition weights
	 * (applications.xml's dag_partition_weights) instead of using an even EQUAL/
	 * LAYER_EQUAL split - see getTaskDagPartitionWeights(). */
	public boolean isTaskDagPartitionWeighted(int taskType)
	{
		return taskDagPartitionWeights[taskType] != null;
	}

	/** ONAT: per-layer, per-node partition weight fractions for this task type's DAG,
	 * in dependency order (layer 0 first) matching getTaskDagLayers()'s per-layer node
	 * counts exactly - every value across the whole DAG sums to 1.0 (validated at parse
	 * time). Only valid when isTaskDagPartitionWeighted(taskType) is true. */
	public double[][] getTaskDagPartitionWeights(int taskType)
	{
		return taskDagPartitionWeights[taskType];
	}

	/**
	 * Validates that a required attribute exists in an XML element.
	 * Throws exception if the attribute is missing or empty.
	 * 
	 * @param element XML element to check
	 * @param key Attribute name to validate
	 * @throws IllegalArgumentException if attribute is missing or empty
	 */
	private void isAttributePresent(Element element, String key) {
		String value = element.getAttribute(key);
		if (value.isEmpty() || value == null){
			throw new IllegalArgumentException("Attribute '" + key + "' is not found in '" + element.getNodeName() +"'");
		}
	}

	/**
	 * Validates that a required child element exists in an XML element.
	 * Throws exception if the child element is missing or empty.
	 * 
	 * @param element Parent XML element to check
	 * @param key Child element name to validate
	 * @throws IllegalArgumentException if child element is missing or empty
	 */
	private void isElementPresent(Element element, String key) {
		try {
			String value = element.getElementsByTagName(key).item(0).getTextContent();
			if (value.isEmpty() || value == null){
				throw new IllegalArgumentException("Element '" + key + "' is not found in '" + element.getNodeName() +"'");
			}
		} catch (Exception e) {
			throw new IllegalArgumentException("Element '" + key + "' is not found in '" + element.getNodeName() +"'");
		}
	}

	private Boolean checkElement(Element element, String key) {
		Boolean result = true;
		try {
			String value = element.getElementsByTagName(key).item(0).getTextContent();
			if (value.isEmpty() || value == null){
				result = false;
			}
		} catch (Exception e) {
			result = false;
		}

		return result;
	}

	/**
	 * ONAT: reads an optional whole-number host tag that must be above 0 (a UAV's speed, radius or
	 * altitude), 0 when the tag is absent.
	 *
	 * @throws IllegalArgumentException (naming the host) if the tag is not a whole number above 0
	 */
	private int parsePositiveHostInteger(Element hostElement, String key, int hostId) {
		if (!checkElement(hostElement, key))
			return 0;
		String text = hostElement.getElementsByTagName(key).item(0).getTextContent().trim();
		try {
			int value = Integer.parseInt(text);
			if (value > 0)
				return value;
		} catch (NumberFormatException e) {
			// reported below
		}
		throw new IllegalArgumentException("Host " + hostId + " of edge_devices.xml has " + key + " '" + text + "' (a whole number above 0 is required)");
	}

	/**
	 * Splits text on top-level commas only - any comma nested inside parentheses is
	 * kept as part of its enclosing token, regardless of paren "type"/matching (depth
	 * is simply incremented on every '(' and decremented on every ')'). Used both for
	 * applications.xml's dag_partition_weights tag and for task_partition_policies
	 * entries that encode their own weights in the policy name itself (e.g.
	 * "FULL_(0.1,(0.4,0.4),0.1)"), so such an entry survives as ONE policy string
	 * instead of being shredded by a naive comma split.
	 */
	private static List<String> splitTopLevelCommaList(String text) {
		List<String> tokens = new ArrayList<String>();
		int depth = 0;
		StringBuilder current = new StringBuilder();
		for (char c : text.toCharArray()) {
			if (c == '(') depth++;
			if (c == ')') depth--;
			if (c == ',' && depth == 0) {
				tokens.add(current.toString().trim());
				current.setLength(0);
			} else {
				current.append(c);
			}
		}
		if (current.toString().trim().length() > 0) {
			tokens.add(current.toString().trim());
		}
		return tokens;
	}

	/**
	 * Parses an applications.xml dag_partition_weights tag into a per-layer array of
	 * per-node weight fractions (same layer order/sizes as dag_layers) - e.g. the text
	 * "0.1, (0.5, 0.3), 0.1" for a 1,2,1 DAG becomes {{0.1}, {0.5, 0.3}, {0.1}}. A
	 * layer with exactly one node may be written as a bare number (no parens); a layer
	 * with 2+ nodes MUST be parenthesized with exactly that many comma-separated
	 * values. Validates the per-layer node counts match layerSizes and that every
	 * weight across the WHOLE dag sums to 1.0 (within a small epsilon), throwing
	 * IllegalArgumentException (caught by parseApplicationsXML's try/catch, which
	 * terminates the simulation with a clear message) otherwise.
	 */
	private double[][] parseDagPartitionWeights(String taskName, String text, int[] layerSizes) {
		List<String> tokens = splitTopLevelCommaList(text);

		if (tokens.size() != layerSizes.length) {
			throw new IllegalArgumentException("App '" + taskName + "': dag_partition_weights has "
					+ tokens.size() + " layer entries but dag_layers defines " + layerSizes.length + " layers");
		}

		double[][] weights = new double[layerSizes.length][];
		double total = 0;
		for (int l = 0; l < tokens.size(); l++) {
			String token = tokens.get(l);
			String[] valueTokens = (token.startsWith("(") && token.endsWith(")"))
					? token.substring(1, token.length() - 1).split(",")
					: new String[] { token };

			if (valueTokens.length != layerSizes[l]) {
				throw new IllegalArgumentException("App '" + taskName + "': dag_partition_weights layer " + l
						+ " has " + valueTokens.length + " value(s) but dag_layers defines " + layerSizes[l]
						+ " node(s) for that layer");
			}

			weights[l] = new double[valueTokens.length];
			for (int n = 0; n < valueTokens.length; n++) {
				double weight = Double.parseDouble(valueTokens[n].trim());
				if (weight <= 0) {
					throw new IllegalArgumentException("App '" + taskName + "': dag_partition_weights layer " + l
							+ " node " + n + " must be a positive number, got " + weight);
				}
				weights[l][n] = weight;
				total += weight;
			}
		}

		if (Math.abs(total - 1.0) > 1e-6) {
			throw new IllegalArgumentException("App '" + taskName + "': dag_partition_weights values must add up to 1.0, got " + total);
		}

		return weights;
	}

	/**
	 * ONAT: reads an optional RAM tag (MB) of an application - 0 when the tag is absent.
	 * Must be a finite, non-negative number.
	 */
	private double parseRamValue(String taskName, Element appElement, String tag) {
		if (!checkElement(appElement, tag))
			return 0;

		String text = appElement.getElementsByTagName(tag).item(0).getTextContent().trim();
		double value = Double.parseDouble(text);
		if (Double.isNaN(value) || Double.isInfinite(value) || value < 0) {
			throw new IllegalArgumentException("App '" + taskName + "': " + tag
					+ " must be a non-negative number of MB, got '" + text + "'");
		}
		return value;
	}

	private void parseApplicationsXML(String filePath)
	{
		Document doc = null;
		try {	
			File devicesFile = new File(filePath);
			DocumentBuilderFactory dbFactory = DocumentBuilderFactory.newInstance();
			DocumentBuilder dBuilder = dbFactory.newDocumentBuilder();
			doc = dBuilder.parse(devicesFile);
			doc.getDocumentElement().normalize();

			String mandatoryAttributes[] = {
					"usage_percentage", //usage percentage [0-100]
					"prob_cloud_selection", //prob. of selecting cloud [0-100]
					"poisson_interarrival", //poisson mean (sec)
					"active_period", //active period (sec)
					"idle_period", //idle period (sec)
					"data_upload", //avg data upload (KB)
					"data_download", //avg data download (KB)
					"task_length", //avg task length (MI)
					"required_core", //required # of core
					"vm_utilization_on_edge", //vm utilization on edge vm [0-100]
					"vm_utilization_on_cloud", //vm utilization on cloud vm [0-100]
					"vm_utilization_on_mobile", //vm utilization on mobile vm [0-100]
			"delay_sensitivity"}; //delay_sensitivity [0-1]

			String optionalAttributes[] = {
			"max_delay_requirement"}; //maximum delay requirement (sec)

			NodeList appList = doc.getElementsByTagName("application");
			taskLookUpTable = new double[appList.getLength()]
					[mandatoryAttributes.length + optionalAttributes.length];

			taskNames = new String[appList.getLength()];
			taskPartitionable = new boolean[appList.getLength()];
			taskPartitionCount = new int[appList.getLength()];
			taskPartitionStrategy = new String[appList.getLength()];
			taskDagEnabled = new boolean[appList.getLength()];
			taskDagLayers = new int[appList.getLength()][];
			taskDagPartitionWeights = new double[appList.getLength()][][];
			taskTimeout = new double[appList.getLength()];
			taskServiceIndex = new int[appList.getLength()];
			taskQueueRam = new double[appList.getLength()];
			double[] taskServiceRam = new double[appList.getLength()];
			for (int i = 0; i < appList.getLength(); i++) {
				Node appNode = appList.item(i);

				Element appElement = (Element) appNode;
				isAttributePresent(appElement, "name");
				String taskName = appElement.getAttribute("name");
				taskNames[i] = taskName;
				taskPartitionable[i] = false;
				taskPartitionCount[i] = 1;
				taskPartitionStrategy[i] = "EQUAL";
				taskDagEnabled[i] = false;
				taskDagLayers[i] = null;
				taskDagPartitionWeights[i] = null;
				taskTimeout[i] = 0;
				// ONAT: defaults to this app's own 0-based position (same as its
				// Task.getTaskType()) - only needs overriding via service_index if a
				// scenario wants UAV service_capability lists (edge_devices.xml) to use
				// labels other than plain applications.xml order.
				taskServiceIndex[i] = i;
				if(checkElement(appElement, "service_index"))
					taskServiceIndex[i] = Integer.parseInt(appElement.getElementsByTagName("service_index").item(0).getTextContent().trim());
				// ONAT: optional UAV RAM costs (MB), both 0 when absent so an application
				// that doesn't set them never costs any RAM: service_ram is spent once per
				// UAV that hosts this app's service (see UAV.getServiceRam()), queue_ram by
				// every task of this app while it is queued or running on a UAV (see
				// Task.getQueueRam()).
				taskServiceRam[i] = parseRamValue(taskName, appElement, "service_ram");
				taskQueueRam[i] = parseRamValue(taskName, appElement, "queue_ram");
				if(checkElement(appElement, "partitionable"))
					taskPartitionable[i] = Boolean.parseBoolean(appElement.getElementsByTagName("partitionable").item(0).getTextContent());
				if(checkElement(appElement, "partition_count"))
					taskPartitionCount[i] = Math.max(1, Integer.parseInt(appElement.getElementsByTagName("partition_count").item(0).getTextContent()));
				if(checkElement(appElement, "partition_strategy"))
					taskPartitionStrategy[i] = appElement.getElementsByTagName("partition_strategy").item(0).getTextContent();
				// ONAT: per-app hard task-timeout (seconds) - <=0 (the default, when absent)
				// disables it for this app entirely, see DefaultMobileDeviceManager's
				// TASK_TIMEOUT handling.
				if(checkElement(appElement, "task_timeout"))
					taskTimeout[i] = Double.parseDouble(appElement.getElementsByTagName("task_timeout").item(0).getTextContent());
				// ONAT: dag_layers (e.g. "1,3,2,1") marks this app as a DAG task - a
				// partitionable task whose children are grouped into dependent layers
				// instead of one flat independent batch. It implies partitionable=true
				// and overrides partition_count with the sum of every layer's size,
				// regardless of what those tags say (so an app can supply either style,
				// not both, without conflicting).
				if(checkElement(appElement, "dag_layers")) {
					String[] layerTokens = appElement.getElementsByTagName("dag_layers").item(0).getTextContent().split(",");
					int[] layers = new int[layerTokens.length];
					int totalSubtaskCount = 0;
					for(int d=0; d<layerTokens.length; d++) {
						layers[d] = Math.max(1, Integer.parseInt(layerTokens[d].trim()));
						totalSubtaskCount += layers[d];
					}
					taskDagEnabled[i] = true;
					taskDagLayers[i] = layers;
					taskPartitionable[i] = true;
					taskPartitionCount[i] = totalSubtaskCount;

					// ONAT: dag_partition_weights (e.g. "0.1, (0.5, 0.3), 0.1" for a
					// 1,2,1 DAG) gives each node of each layer an explicit fraction of
					// the whole task's length/upload/download instead of an even split -
					// a layer with exactly one node may be written as a bare number, a
					// layer with 2+ nodes must be parenthesized with exactly that many
					// comma-separated values. Optional - takes precedence over
					// partition_strategy for this app when present (see
					// DefaultMobileDeviceManager.splitTaskPropertyIntoDagLayers).
					if(checkElement(appElement, "dag_partition_weights")) {
						String weightsText = appElement.getElementsByTagName("dag_partition_weights").item(0).getTextContent();
						taskDagPartitionWeights[i] = parseDagPartitionWeights(taskName, weightsText, layers);
					}
				}
				else if(checkElement(appElement, "dag_partition_weights")) {
					throw new IllegalArgumentException("dag_partition_weights requires dag_layers to be set for app '" + taskName + "'");
				}

				for(int m=0; m<mandatoryAttributes.length; m++){
					isElementPresent(appElement, mandatoryAttributes[m]);
					taskLookUpTable[i][m] = Double.parseDouble(appElement.
							getElementsByTagName(mandatoryAttributes[m]).item(0).getTextContent());
				}


				for(int o=0; o<optionalAttributes.length; o++){
					double value = 0;
					if(checkElement(appElement, optionalAttributes[o]))
						value =  Double.parseDouble(appElement.getElementsByTagName(optionalAttributes[o]).item(0).getTextContent());

					taskLookUpTable[i][mandatoryAttributes.length + o] = value;
				}
			}

			// ONAT: service_ram belongs to the service, but is declared on the apps - so the
			// apps sharing a service_index must agree on it
			serviceRamByIndex = new HashMap<Integer, Double>();
			for (int i = 0; i < appList.getLength(); i++) {
				Double declared = serviceRamByIndex.putIfAbsent(taskServiceIndex[i], taskServiceRam[i]);
				if (declared != null && declared.doubleValue() != taskServiceRam[i]) {
					throw new IllegalArgumentException("App '" + taskNames[i] + "': service_ram " + taskServiceRam[i]
							+ " differs from the " + declared + " another app declares for the same service_index "
							+ taskServiceIndex[i] + " - service_ram is per service, so apps sharing a service_index must agree");
				}
			}
		} catch (Exception e) {
			SimLogger.printLine("Edge Devices XML cannot be parsed! Terminating simulation...");
			e.printStackTrace();
			System.exit(1);
		}
	}

	/**
	 * ONAT: parses a streams.xml file - each {@code <stream name="...">} is a DAG whose nodes
	 * are applications (by applications.xml name) instead of sub-tasks:
	 * <pre>
	 * usage_percentage     share (%) of devices whose request type is this stream (same
	 *                      meaning as an application's, the two are drawn from together)
	 * poisson_interarrival mean seconds between this stream's requests while a device is active
	 * active_period        seconds a device keeps requesting this stream
	 * idle_period          seconds it then stays silent before the next active period
	 * task_timeout         (optional) soft timeout of the WHOLE stream in seconds, 0/absent = off
	 * dag_layers           e.g. 1,2,1 - parallel nodes per layer, as in applications.xml
	 * dag_services         e.g. A, (B, C), D - the application of every node, per layer; a
	 *                      one-node layer is a bare name, a larger one is parenthesized
	 * </pre>
	 * Only these fields exist on a stream: while an application runs as a node of a stream,
	 * its own usage_percentage/active_period/idle_period/poisson_interarrival/task_timeout have
	 * no effect (the stream's values govern), only its workload (task_length, data_upload,
	 * data_download, utilization, partitioning, ...) is used. A null/missing file means no streams.
	 */
	private void parseStreamsXML(String filePath)
	{
		streamNames = new String[0];
		streamUsagePercentage = new double[0];
		streamPoissonInterarrival = new double[0];
		streamActivePeriod = new double[0];
		streamIdlePeriod = new double[0];
		streamTimeout = new double[0];
		streamNodeApplications = new int[0][][];

		if(filePath == null)
			return;

		try {
			DocumentBuilderFactory dbFactory = DocumentBuilderFactory.newInstance();
			DocumentBuilder dBuilder = dbFactory.newDocumentBuilder();
			Document doc = dBuilder.parse(new File(filePath));
			doc.getDocumentElement().normalize();

			String mandatoryTags[] = {"usage_percentage", "poisson_interarrival", "active_period",
					"idle_period", "dag_layers", "dag_services"};

			NodeList streamList = doc.getElementsByTagName("stream");
			int numOfStreams = streamList.getLength();
			String[] names = new String[numOfStreams];
			double[] usage = new double[numOfStreams];
			double[] interarrival = new double[numOfStreams];
			double[] active = new double[numOfStreams];
			double[] idle = new double[numOfStreams];
			double[] timeout = new double[numOfStreams];
			int[][][] nodeApplications = new int[numOfStreams][][];

			for (int i = 0; i < numOfStreams; i++) {
				Element streamElement = (Element) streamList.item(i);
				isAttributePresent(streamElement, "name");
				String streamName = streamElement.getAttribute("name");

				// A stream shares its log file naming (<name>_GENERIC.log) with applications
				if(findApplicationIndex(streamName) >= 0)
					throw new IllegalArgumentException("Stream '" + streamName + "' has the same name as an application");
				for (int p = 0; p < i; p++) {
					if(names[p].equals(streamName))
						throw new IllegalArgumentException("Stream name '" + streamName + "' is defined more than once");
				}
				names[i] = streamName;

				for (String tag : mandatoryTags) {
					isElementPresent(streamElement, tag);
				}

				usage[i] = Double.parseDouble(getChildText(streamElement, "usage_percentage"));
				interarrival[i] = Double.parseDouble(getChildText(streamElement, "poisson_interarrival"));
				active[i] = Double.parseDouble(getChildText(streamElement, "active_period"));
				idle[i] = Double.parseDouble(getChildText(streamElement, "idle_period"));
				timeout[i] = 0;
				if(checkElement(streamElement, "task_timeout"))
					timeout[i] = Double.parseDouble(getChildText(streamElement, "task_timeout"));

				if(usage[i] < 0 || usage[i] > 100)
					throw new IllegalArgumentException("Stream '" + streamName + "': usage_percentage must be in [0, 100], got " + usage[i]);
				if(interarrival[i] <= 0)
					throw new IllegalArgumentException("Stream '" + streamName + "': poisson_interarrival must be positive, got " + interarrival[i]);
				if(active[i] <= 0)
					throw new IllegalArgumentException("Stream '" + streamName + "': active_period must be positive, got " + active[i]);
				if(idle[i] < 0)
					throw new IllegalArgumentException("Stream '" + streamName + "': idle_period must not be negative, got " + idle[i]);

				String[] layerTokens = getChildText(streamElement, "dag_layers").split(",");
				int[] layerSizes = new int[layerTokens.length];
				for (int l = 0; l < layerTokens.length; l++) {
					layerSizes[l] = Integer.parseInt(layerTokens[l].trim());
					if(layerSizes[l] < 1)
						throw new IllegalArgumentException("Stream '" + streamName + "': dag_layers values must be at least 1, got " + layerSizes[l]);
				}

				nodeApplications[i] = parseStreamDagServices(streamName, getChildText(streamElement, "dag_services"), layerSizes);
			}

			streamNames = names;
			streamUsagePercentage = usage;
			streamPoissonInterarrival = interarrival;
			streamActivePeriod = active;
			streamIdlePeriod = idle;
			streamTimeout = timeout;
			streamNodeApplications = nodeApplications;
		} catch (Exception e) {
			SimLogger.printLine("Streams XML cannot be parsed! Terminating simulation...");
			e.printStackTrace();
			System.exit(1);
		}
	}

	private String getChildText(Element element, String key) {
		return element.getElementsByTagName(key).item(0).getTextContent().trim();
	}

	/** Index of the application with this name in applications.xml, or -1 if there is none. */
	private int findApplicationIndex(String applicationName) {
		for (int i = 0; i < taskNames.length; i++) {
			if(taskNames[i].equals(applicationName))
				return i;
		}
		return -1;
	}

	/**
	 * Parses a streams.xml dag_services tag into the applications.xml index of every node,
	 * per layer (same layer order/sizes as dag_layers) - e.g. "A, (B, C), D" for a 1,2,1
	 * stream becomes {{A}, {B, C}, {D}}. Same grammar as dag_partition_weights: a layer with
	 * exactly one node may be a bare name, a layer with 2+ nodes must be parenthesized. The
	 * same application may appear more than once (e.g. "(A, A)" runs it twice in parallel).
	 */
	private int[][] parseStreamDagServices(String streamName, String text, int[] layerSizes) {
		List<String> tokens = splitTopLevelCommaList(text);

		if (tokens.size() != layerSizes.length) {
			throw new IllegalArgumentException("Stream '" + streamName + "': dag_services has "
					+ tokens.size() + " layer entries but dag_layers defines " + layerSizes.length + " layers");
		}

		int[][] nodeApplications = new int[layerSizes.length][];
		for (int l = 0; l < tokens.size(); l++) {
			String token = tokens.get(l);
			String[] nameTokens = (token.startsWith("(") && token.endsWith(")"))
					? token.substring(1, token.length() - 1).split(",")
					: new String[] { token };

			if (nameTokens.length != layerSizes[l]) {
				throw new IllegalArgumentException("Stream '" + streamName + "': dag_services layer " + l
						+ " has " + nameTokens.length + " application(s) but dag_layers defines " + layerSizes[l]
						+ " node(s) for that layer");
			}

			nodeApplications[l] = new int[nameTokens.length];
			for (int n = 0; n < nameTokens.length; n++) {
				String applicationName = nameTokens[n].trim();
				int applicationIndex = findApplicationIndex(applicationName);
				if (applicationIndex < 0) {
					throw new IllegalArgumentException("Stream '" + streamName + "': dag_services layer " + l
							+ " refers to unknown application '" + applicationName + "'");
				}
				nodeApplications[l][n] = applicationIndex;
			}
		}

		return nodeApplications;
	}

	private void parseEdgeDevicesXML(String filePath)
	{
		try {	
			File devicesFile = new File(filePath);
			DocumentBuilderFactory dbFactory = DocumentBuilderFactory.newInstance();
			DocumentBuilder dBuilder = dbFactory.newDocumentBuilder();
			edgeDevicesDoc = dBuilder.parse(devicesFile);
			edgeDevicesDoc.getDocumentElement().normalize();

			edgeHostServiceCapability = new ArrayList<int[]>();
			edgeHostVmRam = new ArrayList<Integer>();
			edgeHostRole = new ArrayList<String>();
			edgeHostIntegerTags = new HashMap<String, List<Integer>>();
			for (String tag : HOST_INTEGER_TAGS)
				edgeHostIntegerTags.put(tag, new ArrayList<Integer>());

			NodeList datacenterList = edgeDevicesDoc.getElementsByTagName("datacenter");
			for (int i = 0; i < datacenterList.getLength(); i++) {
				NUM_OF_EDGE_DATACENTERS++;
				Node datacenterNode = datacenterList.item(i);

				Element datacenterElement = (Element) datacenterNode;
				isAttributePresent(datacenterElement, "arch");
				isAttributePresent(datacenterElement, "os");
				isAttributePresent(datacenterElement, "vmm");
				isElementPresent(datacenterElement, "costPerBw");
				isElementPresent(datacenterElement, "costPerSec");
				isElementPresent(datacenterElement, "costPerMem");
				isElementPresent(datacenterElement, "costPerStorage");

				Element location = (Element)datacenterElement.getElementsByTagName("location").item(0);
				isElementPresent(location, "attractiveness");
				isElementPresent(location, "wlan_id");
				isElementPresent(location, "x_pos");
				isElementPresent(location, "y_pos");

				String attractiveness = location.getElementsByTagName("attractiveness").item(0).getTextContent();
				int placeTypeIndex = Integer.parseInt(attractiveness);
				if(NUM_OF_PLACE_TYPES < placeTypeIndex+1)
					NUM_OF_PLACE_TYPES = placeTypeIndex+1;

				NodeList hostList = datacenterElement.getElementsByTagName("host");
				for (int j = 0; j < hostList.getLength(); j++) {
					NUM_OF_EDGE_HOSTS++;
					Node hostNode = hostList.item(j);

					Element hostElement = (Element) hostNode;
					isElementPresent(hostElement, "core");
					isElementPresent(hostElement, "mips");
					isElementPresent(hostElement, "ram");
					isElementPresent(hostElement, "storage");

					// ONAT: optional UAV service-capability restriction - a comma
					// separated list of app service_index values (see
					// SimSettings.getTaskServiceIndex()) this host's UAV is allowed to
					// run. Absent/empty (the default) means UNRESTRICTED - this UAV can
					// run every app, preserving pre-existing "every UAV can run every
					// task" behavior for any edge_devices.xml that doesn't set it (see
					// UAV.canServeTaskType()/UAVEdgeOrchestrator.getUAVToOffloadTo()).
					int[] serviceCapability = null;
					if(checkElement(hostElement, "service_capability")) {
						String capabilityText = hostElement.getElementsByTagName("service_capability").item(0).getTextContent();
						List<String> capabilityTokens = splitTopLevelCommaList(capabilityText);
						serviceCapability = new int[capabilityTokens.size()];
						for(int c=0; c<capabilityTokens.size(); c++)
							serviceCapability[c] = Integer.parseInt(capabilityTokens.get(c).trim());
					}
					edgeHostServiceCapability.add(serviceCapability);

					// ONAT: optional UAV role and whole-number properties (speed, radii, altitude) of this
					// host's UAV. A host without them is a worker with the UAV's defaults.
					String role = UAV_ROLE_WORKER;
					if(checkElement(hostElement, "role")) {
						role = hostElement.getElementsByTagName("role").item(0).getTextContent().trim().toUpperCase();
						if (!role.equals(UAV_ROLE_WORKER) && !role.equals(UAV_ROLE_SEARCHER))
							throw new IllegalArgumentException("Host " + (NUM_OF_EDGE_HOSTS - 1) + " of edge_devices.xml has role '" + role
									+ "' (supported: " + UAV_ROLE_WORKER + ", " + UAV_ROLE_SEARCHER + ")");
					}
					edgeHostRole.add(role);
					for (String tag : HOST_INTEGER_TAGS)
						edgeHostIntegerTags.get(tag).add(parsePositiveHostInteger(hostElement, tag, NUM_OF_EDGE_HOSTS - 1));
					// ONAT: the RAM of this host's VM (its first <VM>, see UAV.getVm()) is what
					// every UAV RAM check uses - never the host's own <ram> - so it is recorded
					// per host here, -1 if the host declares no VM
					NodeList vmList = hostElement.getElementsByTagName("VM");
					edgeHostVmRam.add(-1);
					for (int k = 0; k < vmList.getLength(); k++) {
						NUM_OF_EDGE_VMS++;
						Node vmNode = vmList.item(k);

						Element vmElement = (Element) vmNode;
						isAttributePresent(vmElement, "vmm");
						isElementPresent(vmElement, "core");
						isElementPresent(vmElement, "mips");
						isElementPresent(vmElement, "ram");
						isElementPresent(vmElement, "storage");

						if (k == 0)
							edgeHostVmRam.set(edgeHostVmRam.size() - 1, Integer.parseInt(vmElement.getElementsByTagName("ram").item(0).getTextContent().trim()));
					}
				}
			}

		} catch (Exception e) {
			SimLogger.printLine("Edge Devices XML cannot be parsed! Terminating simulation...");
			e.printStackTrace();
			System.exit(1);
		}
	}
}
