# EdgeCloudSim — Project Status & Extension Guide

> Living reference document. Keep this up to date whenever a class is added, moved,
> or a new extension point is wired in. Written for both the maintainer and any AI
> assistant working on this repo — when in doubt, grep for the class names below
> rather than trusting line numbers, since the file evolves.

## 1. What this is

This is a fork of [EdgeCloudSim](https://github.com/CagataySonmez/EdgeCloudSim) (built on
CloudSim) extended with:
- **UAV / mobile edge servers**: edge hosts that physically move (`mobility/uav`,
  `edge_server/uav`, `edge_orchestrator/uav`, `network/uav`).
- **Task partitioning**: a task can be split into N sub-tasks ("children") offloaded
  together, with results re-aggregated (`edge_client/DefaultMobileDeviceManager`,
  `edge_client/Task`, `utils/TaskProperty`, `core/SimSettings`). A partitioned task can
  also be a **DAG** (tutorial15+): sub-tasks are grouped into dependent LAYERS
  (`applications.xml`'s `dag_layers`) instead of one flat independent batch - layer L
  only starts once every sub-task in layer L-1 has completed, while sub-tasks within the
  same layer run in parallel. See §6.3b. Layer transitions incur a simulated UAV relay
  delay (`uav_bandwidth` config, `NetworkModel.getInterLayerDelay`) only for the output
  that has to move to a *different* UAV than the one that produced it - see §6.3c.
- **Soft task-timeout**: any task (plain or partitioned/DAG) still in flight
  (uploading/processing/downloading) `task_timeout` seconds after its own creation gets
  ONE `TASK_STATUS.TIMED_OUT` outcome logged, but keeps running to completion unaffected
  - it is NOT cancelled. Disabled by default (`task_timeout<=0`). See §6.9.
- **Streams** (tutorial18+): a request can be a *stream* (`streams.xml`) instead of a plain
  application - a DAG (`dag_layers`, e.g. `1,2,1`) whose nodes are **applications/services**
  instead of sub-tasks. Layer L starts once every node of layer L-1 has completed - and, like a
  DAG application's layers, after the finished layer's output has been relayed between UAVs
  (§6.3c) - the nodes of a layer run in parallel, each node is offloaded to a UAV hosting its
  service (or dropped, which fails the whole stream). A stream has its OWN `usage_percentage`/active/idle/
  `poisson_interarrival`/`task_timeout`; the applications it runs ignore theirs while they are
  its nodes. An application can still be requested on its own, and can itself be a DAG of
  sub-tasks. See §6.11.
- **Service-aware UAV mobility & world events** (tutorial19+): three more centralized UAV
  policies (`SERVICE_KMEANS`, `SERVICE_APF`, `SERVICE_CAPACITY_FILL`, the service-aware
  counterparts of `PRIORITY_KMEANS`/`APF`/`CAPACITY_FILL`) move every UAV towards the requests
  for the services IT hosts instead of towards users in general, and **world events** listed one by one in an `events.xml`
  (`events/WorldEvent`: a place, a time window and a request) make crowds gather and request one
  thing, so such requests - and the UAVs that serve them - move across the map. See §6.12.
- **Searcher UAVs & grid mobility** (tutorial20+): the swarm's UAVs get a role, a speed and a service
  radius of their own in `edge_devices.xml`. SEARCHER UAVs (weaker, but faster and with a bigger
  radius) serve no user and fly circles - one per cell of a grid of `searcher_grid_cells` equal cells
  (`SwarmUAVMobility`/`SearcherGrid`, policy `SEARCHER_GRID`) - mirror images of one another, each as big
  as its cell allows, that meet their neighbours once a lap. The compute UAVs (the other hosts) move by their own
  policy (`compute_uav_mobility_policy`, `LOCAL_FORCE`), knowing only the compute UAVs they can talk to - there is
  no cloud - and never seeing the searchers. See §6.13.
- **tutorial8's SAR scenario**: a second, independent population of mobile devices
  (Search & Rescue team members) sharing the world with normal users.
- A progression of tutorials (`tutorial1`..`tutorial8`) and older `sample_app1`..`sample_app5`
  that each layer on one more feature on top of vanilla EdgeCloudSim.

The codebase follows EdgeCloudSim's original **abstract-class-plus-factory** design:
`ScenarioFactory` is the single seam that plugs a scenario's concrete implementations
(mobility, network, orchestrator, servers, load generator) into the generic simulation
engine (`SimManager`). Every "add a new X" task below is really "write a new subclass
and return it from a `ScenarioFactory`".

## 2. High-level architecture

```mermaid
flowchart TB
    MainApp -->|constructs| SF[ScenarioFactory impl<br/>e.g. SampleScenarioFactory]
    MainApp -->|constructs| SimManager
    SimManager -->|asks factory for each component| SF
    SF --> MobilityModel
    SF --> LoadGeneratorModel
    SF --> NetworkModel
    SF --> EdgeOrchestrator
    SF --> EdgeServerManager
    SF --> CloudServerManager
    SF --> MobileServerManager
    SF --> MobileDeviceManager
    SF -.optional.-> UAVMobilityModel

    SimManager -->|schedules CREATE_TASK per device| LoadGeneratorModel
    LoadGeneratorModel -->|pre-built TaskProperty list| MobileDeviceManager
    MobileDeviceManager -->|submitTask| EdgeOrchestrator
    EdgeOrchestrator -->|getDeviceToOffload / getVmToOffload(s)| EdgeServerManager
    EdgeOrchestrator --> CloudServerManager
    EdgeOrchestrator --> MobileServerManager
    MobileDeviceManager -->|delay calc| NetworkModel
    NetworkModel -->|location lookup| MobilityModel
    UAVMobilityModel -->|moves| EdgeServerManager
    SimManager --> SimLogger
```

`SimSettings` is a singleton read by almost every class above (config properties +
`applications.xml` + `edge_devices.xml`), so it's the de-facto "global config bus."

## 3. Core framework classes (by package)

### `core/` — wiring & config
| Class | Role |
|---|---|
| `ScenarioFactory` (interface) | The extension seam. One method per pluggable component. **Every scenario implements this.** Has one `default` method (`getEdgeMobilityModel()` → `DefaultUAVMobility`, i.e. static/non-mobile edge servers) so old scenarios that predate UAVs still compile. |
| `SimManager` | Singleton `SimEntity`. Owns all component instances, drives the CloudSim event loop (`CREATE_TASK`, `CHECK_ALL_VM`, `GET_LOAD_LOG`, `PRINT_PROGRESS`, `STOP_SIMULATION`, `GET_UAV_LOCATION_LOG`), starts/stops datacenters, and is the global lookup (`SimManager.getInstance()....`) used everywhere else instead of dependency injection. |
| `SimSettings` | Singleton config loader/holder. Parses the `.properties` file, `edge_devices.xml`, `applications.xml` (and, via the 4-argument `initialize(...)` overload, an optional `streams.xml` - tutorial18+; the 3-argument form every older tutorial calls means "no streams") into typed getters. **Any new config knob goes here first** (comment in the file literally says so). Also owns constant IDs (`CLOUD_DATACENTER_ID`, `GENERIC_EDGE_DEVICE_ID`, ...) and the `VM_TYPES`/`NETWORK_DELAY_TYPES` enums. The UAV link congestion knobs `getNetworkCongestion()`, `getLinkLoadWindow()`, `getLinkLossMax()`, `getLinkLossExponent()` (`network_congestion`, `link_load_window`, `link_loss_max`, `link_loss_exponent`, see the `UAVNetworkModel` row) are defaulted to off. |
| `CloudletSchedulerSpaceShared_Custom` | The per-VM cloudlet scheduler every edge/cloud/mobile VM is created with (CloudSim's `CloudletSchedulerSpaceShared` + a floor on the submit-time finish estimate so very short tasks can't get stuck in the exec list - see §7). Use it for any new VM-creating manager. |

### `mobility/` — device movement
| Class | Role |
|---|---|
| `MobilityModel` (abstract) | `initialize()` + `getLocation(deviceId, time)` + `isActive(deviceId, time)` (default `true`; override to report a device as not-yet-present, e.g. a staged population before its entry time — see `tutorial8.SARTeamMobilityModel`) + `getPriority(deviceId, time)` (default `1.0`; relative weight this device's position should carry when location-consuming code centroids/averages multiple users together, e.g. `4.0` = counts as 4 ordinary users — see `tutorial8.SARTeamMobilityModel`/`VORONOI`). Base for **mobile user** movement. |
| `NomadicMobility` | Discrete place-to-place movement (devices "teleport" between hotspots after exponential dwell time), reading place types from `edge_devices.xml`. |
| `mobility/uav/UAVMobilityModel` (abstract `SimEntity`) | Base for **edge-server (UAV) movement**. Event-driven (`SimSettings.EDGE_SERVER_MOVE` tag) rather than pure `getLocation()` lookup — moves are scheduled and applied to `UAV.setPlace()`. |
| `mobility/uav/DefaultUAVMobility` | No-op implementation — makes edge servers static. Returned by `ScenarioFactory.getEdgeMobilityModel()`'s default method, so it's what every pre-UAV tutorial (1–5) effectively gets. |
| `mobility/uav/BasicUAVMobility` | The real UAV policy engine. Constructor takes a policy name string; `processMoveEvent` first checks `isVoronoiPolicy(uavMobilityOption)` (true for `"VORONOI"` or any `"VORONOI_<factor>"` variant - see §6.2/§6.5) and otherwise falls through to a `switch`: `NO`, `RANDOM`, `LOCAL` (chase centroid of *active* users in `SERVICE_RADIUS`), `LOCAL_FORCE` (LOCAL + inverse-square repulsion from other UAVs so they spread out, tuned by private `COORDINATION_RADIUS`/`REPULSION_GAIN`), `ASSIGNED_LOCAL` (fixed round-robin user→UAV assignment, chases assigned group's centroid regardless of range), `GLOBAL` (declared, currently a no-op). The VORONOI branch: each UAV partitions only *active* users within its own `SERVICE_RADIUS` by nearest-UAV, considering only competing UAVs close enough to possibly be nearer (bounded by `2 * SERVICE_RADIUS`, via the triangle inequality - see `VoronoiPartitioner.recalculate`), then chases its own cell's centroid, weighted by each user's `MobilityModel.getPriority(...)` so e.g. SAR members can pull the centroid harder than normal users without affecting the nearest-UAV partition itself. A device outside every UAV's `SERVICE_RADIUS` is left unclaimed (nobody's cell) rather than handed to whichever UAV is globally nearest - every decentralized policy's decision is provably a function of purely local information only, never full-scenario state. All of `LOCAL`/`LOCAL_FORCE`/VORONOI/`ASSIGNED_LOCAL` skip devices where `MobilityModel.isActive(deviceId, time)` is false, so a staged population (e.g. SAR members before `sar_entry_time`) can't trap/skew a UAV. Caches `allUavs` once in `startEntity()`. Only tutorial8 sweeps `LOCAL_FORCE`/`VORONOI` (`NO`/`RANDOM` too, plus `VORONOI_2`/`VORONOI_4` in tutorial9); `LOCAL`/`ASSIGNED_LOCAL` remain available in the shared switch (tutorial6/7 still use them) but were dropped from tutorial8/9's `uav_mobility_options`/plotting config. |
| `mobility/uav/CentralizedUAVMobility` | The centralized UAV controller (tutorial12+): one `SimEntity` that, every `centralized_controller_interval` seconds, picks a target per UAV with the configured policy (`PRIORITY_KMEANS`, `APF`, `CAPACITY_FILL`, `ADAPTIVE_KMEANS`, and from tutorial19 the service-aware `SERVICE_KMEANS`/`SERVICE_APF`/`SERVICE_CAPACITY_FILL`; `isSupportedPolicy()` lists them for `MainApp` validation) and moves it towards it at its max speed. The service-aware cases delegate to `ServiceAwareUavPolicies` (`runServiceAwarePolicy`), feeding it the demand from a `ServiceDemandTracker` and which UAV hosts which service (`uavHostsService[][]`, from `UAV.canServeTaskType`). See §6.12. |
| `mobility/uav/ServiceDemandTracker` | (tutorial19+) A sorted index of the pre-generated `LoadGeneratorModel.getTaskList()`: `snapshot(now, window, lookahead, mobilityModel)` returns the demand a service-aware policy reacts to - one entry per request made in `[now - service_demand_window, now + service_demand_lookahead]`, positioned at its device's position NOW and weighted by `MobilityModel.getPriority`, tagged with the service slot it needs (a stream request yields one entry per node service). |
| `mobility/uav/ServiceAwareUavPolicies` | (tutorial19+) The three target-selection algorithms (`serviceKMeans`, `serviceApf`, `serviceCapacityFill`), pure functions of (UAV positions, who hosts what, demand) returning a target per UAV (`null` = hold). See §6.12. |
| `mobility/uav/SwarmUAVMobility` | (tutorial20+) The mobility `SimEntity` of a swarm with two kinds of UAV, which move by their own rules and never see each other. Searcher policy `SEARCHER_GRID` (`isSupportedSearcherPolicy()`), compute policy `NO` or `LOCAL_FORCE` (`isSupportedComputePolicy()`, from `compute_uav_mobility_policy`; `MainApp` validates both). Every `uav_mobility_interval` seconds it moves ALL the **searchers** (hosts with `<role>SEARCHER</role>`) to where `SearcherGrid` puts them at that time - positions are computed from the clock, not accumulated, so the circles do not drift; they are put on their circles at time 0 in `startEntity()` (the position of a searcher's datacenter in `edge_devices.xml` only decides which cell it belongs to - `SampleEdgeServerManager` does not jitter it) - and every **compute UAV** (every other host) one step: under `LOCAL_FORCE` (`LocalForcePolicy`) it is drawn to the centroid of the active users within its own service radius and pushed away by the compute UAVs it KNOWS - `getKnownComputeUavs(self, uavs)`: the compute UAVs within `UAV.getLinkRadius` (the shorter of the two communication radii, 300 m between compute UAVs) of it, no matter what the rest of the swarm is doing, and never a searcher (a searcher knows no compute UAV, and no searcher feels a compute UAV) - capped at `UAV.getMaxMoveDistance()`, wandering when nothing draws or pushes it. All the compute UAVs decide from the positions at the start of the tick, then all move. **Missions** (not used yet): `assignMission(uav, location)` / `clearMission(uav)` / `hasMission(uav)` send a compute UAV somewhere - it flies there at top speed, stays, and ignores users and other UAVs (which still feel it) until cleared; this is the hook for the searchers' later alerts (§6.13 point 6). Throws in `initialize()` for a non-positive `uav_mobility_interval`. See §6.13. |
| `mobility/uav/LocalForcePolicy` | (tutorial20+) The `LOCAL_FORCE` rule of `BasicUAVMobility` for ONE UAV as a pure function of what it knows: `desiredDisplacement(self, usersInRange, neighbours, repulsionGain)` = vector to the centroid of the users it sees + the sum of an inverse-square repulsion `repulsionGain / distance^2` metres from every neighbour it is given (`local_force_repulsion_gain`, `SimSettings.getLocalForceRepulsionGain()`; `BasicUAVMobility`'s 20000, tutorial20: 250000; two UAVs on the same spot are pushed apart in a random direction). `getSettlingDistance(gain)` = `(2 * gain)^(1/3)`, how far apart two UAVs that see the same users come to rest (34 m for 20000, 79 m for 250000). Unlike `BasicUAVMobility`'s fixed coordination radius of twice the service radius, the neighbours are whoever the caller passes in. |
| `mobility/uav/SearcherGrid` | (tutorial20+) The geometry of the searcher circles, no simulation state: `fromSettings()` reads the searcher hosts (and the datacenter each is in) from `edge_devices.xml` through `SimSettings`, the map bounds, `searcher_grid_cells`, `searcher_border_margin` and `searcher_circle_radius`, and throws `IllegalArgumentException` unless there is exactly ONE searcher per cell, all with the same `<speed>`/`<communication_radius>`, the margin is above 0 and the circle fits its cell (`MainApp` calls it before the sweep so a mistake stops the run up front). `getPosition(hostId, time)` returns the searcher's whole-metre position; also the circle radius, lap time, the closest/farthest neighbour distance and `getContactFraction()` (the share of a lap two neighbours are within the communication radius of each other). Only 4 cells (the quadrants) are supported - 9 is rejected. See §6.13. |
| Application-level mobility models (not in `mobility/`, live under `applications/tutorialN/`) | e.g. `tutorial6.ConvergingMobilityModel` (crowd converges onto 3 hardcoded meeting areas, `ROUND_ROBIN`/`CLOSEST` assignment), `tutorial8.SARTeamMobilityModel` (fixed teams, staged entry, MOVE/STOP cycling, formation offsets), `tutorial8.CombinedMobilityModel` (delegates a `deviceId` range to one sub-model each — the pattern to copy for any "second population"). |


### `task_generator/` — workload generation
| Class | Role |
|---|---|
| `LoadGeneratorModel` (abstract) | Pre-computes the **entire** task timeline before the sim starts (`initializeModel()` → `taskList: List<TaskProperty>`), plus `getTaskTypeOfDevice(deviceId)`. |
| `IdleActiveLoadGenerator` | Default: assigns each device one task type (weighted by `usage_percentage`), alternates active (Poisson task arrivals) / idle periods per `applications.xml`. |
| `task_generator/IdleActiveStreamLoadGenerator` | (tutorial18+) `IdleActiveLoadGenerator` for scenarios that also define **streams** (§6.11): every device is assigned ONE request type - an application or a stream - by drawing from the applications' and the streams' `usage_percentage` together (they must add up to 100, else the sim exits with a clear message), then alternates active/idle using THAT type's own `poisson_interarrival`/`active_period`/`idle_period`. A stream request is a `utils/StreamTaskProperty` carrying one pre-sampled `TaskProperty` per node (sampled exactly like a standalone request of the node's app, so an app that is only a stream node - `usage_percentage` 0 - still gets its size/length distributions). With no streams defined it behaves like `IdleActiveLoadGenerator`. Its steps are `protected` hooks (`getSampledApplications`, `createDistributions`, `createStreamRequest`, the `expRngList` field) so a subclass can reuse the request sampling: tutorial19's `EventLoadGenerator` builds event-driven request lists with them (§6.12). |
| `applications/tutorial8/SARAwareLoadGenerator` | Pattern for **population-aware** generation: splits `applications.xml` app indices into disjoint subsets per population (normal vs SAR), normalizes `usage_percentage` independently within each subset, and delays SAR task generation until `sar_entry_time`. Copy this pattern for any new device population with its own app catalogue. |

### `events/` — world events (tutorial19+)
| Class | Role |
|---|---|
| `events/WorldEvent` | Immutable description of a **world event** - something that happens at a place for a while and makes the people around it request one thing: `name`, `start`/`end` (simulation seconds), a center (`x`,`y`), `radius` (users request only while within it), `attractionRadius` (users within it when the event starts may be drawn to it), `participation` (probability of such a user being drawn), and the request - an application or stream NAME (resolved to a task type with `SimSettings.getTaskTypeByName`) and its `requestInterarrival` (mean seconds between one user's requests while inside). Validates its arguments (unknown request name, `end <= start`, radii, ...) with a clear message; `toLogLine(index)` is the `EVENTS.log` row. Events are plain data: the scenario's `events.xml` (read by `WorldEventLoader`) decides which exist, and its mobility model and load generator act on them - see §6.12. |
| `events/WorldEventLoader` | (tutorial19+) `load(path)` reads an `events.xml` - one `<event name="...">` per event that will happen, each with `start_time`, `end_time`, `x_pos`, `y_pos`, `radius`, `request`, `poisson_interarrival` and the optional `attraction_radius` (default: `radius`) and `participation` (default 1) - into `WorldEvent`s, in file order. Nothing about the events is random. Strict on purpose: a missing/unknown/repeated tag, a non-number, an unknown request name, a repeated or empty event name, a center outside the `*_bound` area or an empty file throws an `IllegalArgumentException` naming the event (`MainApp` prints it and stops), so a typo cannot silently change an experiment. Must run after `SimSettings.initialize` (requests are resolved against `applications.xml`/`streams.xml`). |
| `events/EventsFiles` | (tutorial19+) A tutorial can have several events files: `discover(configFolder, tutorialKey, namesFilePath)` returns an `Entry` (`getName()`, `getPath()`) for every `events*.xml` of its config folder, sorted by file name, each with the name it is run under - the value of `<tutorial>.<file name without .xml>` in `config/event_names.properties` (like `tutorial_names.properties` for tutorials; last duplicate wins, as `java.util.Properties`), or the file name without `.xml` when it has no line. The name is the folder the run's results go to, so it may only contain letters, digits, `_`, `-` and `.` and must be unique within the tutorial (`IllegalArgumentException` otherwise); `single(path)` wraps the one file a command-line run is given. |

### `network/` — delay modeling
| Class | Role |
|---|---|
| `NetworkModel` (abstract) | `getUploadDelay`/`getDownloadDelay(sourceId, destId, Task)` + upload/download start/finish hooks used for queue-state bookkeeping. `getUavRelayDelay(srcHost, dstHost, kb)` is the delay between two particular UAVs - the flat `getInterLayerDelay` link by default, `NO_LINK` (`-1`) when a model says the two cannot reach each other; nothing in the engine calls it yet (the DAG layers still relay over `getInterLayerDelay`). |
| `MM1Queue` | Classic M/M/1 queueing-theory delay model (WLAN/MAN/WAN/GSM tiers) — the "default" network model used by tutorial1-5. |
| `network/uav/UAVNetworkModel` | WLAN delay for the UAV scenarios, driven by real simulation data rather than configured averages: each UAV's WLAN is one shared FCFS link, and a transfer takes the task's **own** payload (`getCloudletFileSize()` for an upload, `getCloudletOutputSize()` for a download; a sub-KB/0 KB payload counts as 1 KB so it is never mistaken for a rejection) divided by the bandwidth at the device↔UAV distance **at transfer time** (Shannon-scaled, see `getBandwidthAtDistance`), plus the wait behind the transfers already booked on that UAV's link (`linkFreeAt`). Returns `0.0` (treated as "link unavailable/reject") when there is no UAV link or the device is outside the UAV's own `getServiceRadius()` (a searcher UAV, tutorial20+, is never picked as the stand-in UAV for a not-yet-placed upload). The delay getters book the transfer themselves (the `*Started`/`*Finished` hooks are no-ops) - `DefaultMobileDeviceManager` asks once per real transfer and always starts it when the result is positive. **Congestion and UAV links**: every UAV has ONE radio (`linkFreeAt`) shared by its user traffic and its UAV traffic; `getUavRelayDelay(srcHost, dstHost, kb)` moves data between two UAVs over a link whose bandwidth falls with their distance like a user's (scaled to `uav_bandwidth`), is `NO_LINK` beyond the shorter of the two UAVs' `getCommunicationRadius()` (`UAV.getLinkRadius`: both radios have to reach - a searcher's 300 m limits its link to a compute UAV that reaches further), and starts when the radios of BOTH ends are free (no caller yet, see `NetworkModel`); and with `network_congestion=LOSS_PENALTY` (default `OFF`, which leaves every tutorial untouched) every transfer - user-UAV and UAV-UAV - takes `payload / bandwidth / (1 - p)` where the loss probability `p = link_loss_max * load ^ link_loss_exponent` (`lossProbability(load)`, the one place to put a real packet-loss model) and the load of a radio is the share of the window `[now - link_load_window, now + link_load_window]` that transfers are (or are already booked to be) on the air (`getLinkLoad`, from `bookedTransfers`). |

### `edge_orchestrator/` — placement decisions
| Class | Role |
|---|---|
| `EdgeOrchestrator` (abstract `SimEntity`) | `initialize()`, `getDeviceToOffload(Task)` (cloud vs edge vs mobile, returns a device-type constant), `getVmToOffload(Task, deviceId)` (pick one VM), and `getVmsToOffload(List<Task>, deviceId)` (**batch** selection for sibling sub-tasks of a partitioned task — default impl just loops `getVmToOffload`; override this if your placement needs to see the whole batch's cumulative load before committing, as `UAVEdgeOrchestrator` does). |
| `BasicEdgeOrchestrator` | Implements `FIRST_FIT`/`NEXT_FIT`/`BEST_FIT`/`WORST_FIT`/`RANDOM_FIT` VM selection, location-aware (`selectVmOnHost`) or global-load-balanced (`selectVmOnLoadBalancer`, only in `TWO_TIER_WITH_EO` scenario) placement on the edge tier, worst-fit-by-capacity on cloud. Policy name comes from `orchestrator_policies` config and is read via `this.policy`. |
| `edge_orchestrator/uav/UAVEdgeOrchestrator` | Always offloads to the (generic) edge tier; picks the least-loaded **UAV whose own service radius (`UAV.getServiceRadius()`) covers the requesting user's location AND that is declared capable of the task's app** (`UAV.canServeTaskType()` — see §6.10) **AND whose VM has the RAM for the task** (`UAV.hasRamFor()`, see §6.10 step 6). **RAM is the only admission check** (tutorial6-19): a task is queued/run on a UAV only if its `queue_ram` fits what the VM has left after the hosted services' `service_ram` and the tasks already there — `vm_utilization_on_edge` no longer admits or rejects anything, it only measures how loaded a UAV is (running + waiting + reserved CPU shares) for the "least loaded" choice and feeds the utilization results. `initialize()` refuses to start (`IllegalArgumentException`) if any application has no `queue_ram` above 0, since a task with no RAM cost would never be rejected. Overrides `getVmsToOffload` to reserve predicted load **and queue RAM** per UAV across a whole sibling batch before binding any of them (avoids over-committing one UAV with several sub-tasks from the same parent task). |

### `edge_server/` — edge (and UAV) infrastructure
| Class | Role |
|---|---|
| `EdgeServerManager` (abstract) | Owns `List<Datacenter>` + per-host `List<EdgeVM>`; `startDatacenters()`/`terminateDatacenters()`/`getAvgUtilization()`. |
| `DefaultEdgeServerManager` | Parses `edge_devices.xml` → CloudSim `Datacenter`/`Host`/`Vm` objects; assigns each host a `Location`, applies a random position jitter (`HOST_POSITION_OFFSET_RANGE`) so co-located hosts don't overlap exactly; uses `EdgeVmAllocationPolicy_Custom`. |
| `EdgeHost` | CloudSim `Host` subclass + a `Location`. |
| `EdgeVM` | CloudSim `Vm` subclass carrying its `VM_TYPES` tag. |
| `EdgeVmAllocationPolicy_Custom` | VM→host allocation policy for edge datacenters. |
| `edge_server/uav/UAV` (extends `EdgeHost`) | Adds `mobilityInterval`/`speed`/`maxMoveDistance`, `SERVICE_RADIUS` (static, the DEFAULT service radius, currently `100`; each UAV has its own `getServiceRadius()` - how far it reaches a USER - an `edge_devices.xml` `<service_radius>` of its host overrides the default, tutorial20+), `getCommunicationRadius()` (how far it reaches another UAV: the host's `<communication_radius>`, the service radius when absent) with `getLinkRadius(other)` (the SHORTER of the two UAVs' communication radii - both radios have to reach) and `isInCommunicationRange(other)`, `getSensingRadius()` (how far it detects events: `<sensing_radius>`, 0 = nothing), `getAltitude()` (`<altitude>`, informational - see §7), a per-UAV `speed` (default `DEFAULT_SPEED` = 15 m/s, overridden by the host's `<speed>`), a `role` (`isSearcher()`, from the host's `<role>`: a **searcher** hosts no service - `canServeTaskType()` is always false and `getServiceRam()` 0 - so it never serves a user; every other UAV is a worker), `isUserInRange(Location)` (Euclidean distance within the UAV's own service radius), `getVm()`/`getCurrentLoad()` convenience accessors, and `canServeTaskType(serviceIndex)` (tutorial17+ — true when unrestricted, i.e. neither `edge_devices.xml` (`service_capability` tag) nor a placement policy gave this host a capability list, or when `serviceIndex` is in that host's list; see §6.10). A second constructor takes the capability list explicitly (tutorial17's `SampleEdgeServerManager` passes it the `ServicePlacementPolicy` result); the original constructor still reads it from `edge_devices.xml`. RAM (§6.10 step 6): `getServiceRam()` (what the hosted services take, fixed — the constructor throws if it exceeds the RAM its VM is declared with), `getQueuedRam()` (what the running + queued tasks hold, read from the VM scheduler's exec/waiting lists), `getFreeRam()` (the VM's own RAM minus both — never the host's `<ram>`) and `hasRamFor(task, reservedRam)`. **This is the class that makes an edge host "a UAV"** — orchestrators/mobility code do `instanceof UAV` / cast to `UAV` to decide UAV-specific behavior; plain `EdgeHost` instances (tutorial1-5) are unaffected. |
| `edge_server/uav/ServicePlacementPolicy` | (tutorial17+) Decides which services (distinct `applications.xml` `service_index` values) every UAV hosts, from a policy name (`service_placement_policies` in `default_config.properties`). `place(numOfUAVs)` returns, per UAV id, its `service_index` list. Policies are a `switch` on the name, like the UAV mobility options: `SINGLE` (one service per UAV, spread as evenly as possible, UAV `i` hosts service `i % #services` — round-robin rather than contiguous blocks, since consecutive UAV ids share a datacenter/start area) and `ALL` (every UAV hosts every service). Reads the services from `SimSettings`, so per-service attributes added to `applications.xml` later (priority, popularity) can feed new policies without changing callers. **Searcher UAVs (tutorial20+) get no service under any policy and are skipped**: `SINGLE` deals the services out over the other UAVs only (the i-th of them hosts service `i % #services`; identical to the above when there are no searchers) and their entry is an empty list, which `UAV` ignores for a searcher (an empty list normally means unrestricted). Every placement is checked against the RAM of the UAVs' VMs (`service_ram` of the hosted services vs the `<ram>` of the host's `<VM>`, never the host's own — see §6.10 step 6): `place()` throws `IllegalStateException` if one doesn't fit, and `validate(numOfUAVs)` does the same check without placing anything (tutorial17-19's `MainApp` call it up front so a sweep fails before its first scenario). A RAM-aware policy reads `SimSettings.getServiceRam(serviceIndex)` / `getVmRamOfEdgeHost(uavId)`. See §6.10. |

### `cloud_server/` — cloud infrastructure (mirrors `edge_server/`)
`CloudServerManager` (abstract) → `DefaultCloudServerManager` (XML-driven, single `localDatacenter`), `CloudVM`, `CloudVmAllocationPolicy_Custom`.

### `edge_client/` — mobile-device-side logic
| Class | Role |
|---|---|
| `MobileDeviceManager` (abstract, extends CloudSim `DatacenterBroker`) | `submitTask(TaskProperty)` is the entry point every task passes through; `getCpuUtilizationModel()`. |
| `DefaultMobileDeviceManager` | The real task lifecycle state machine: upload → (optional) execution on assigned VM → download → logging, PLUS **task partitioning**: `submitTask` branches on `TaskProperty.isPartitionable()`, then on `SimSettings.isTaskDag(taskType)`, into either `submitPartitionableTask(...)` (flat) or `submitDagTask(...)` (layered DAG, tutorial15+ — see §6.3b). Both create a `parentTaskId`, split the task into N children (`splitTaskProperty`/`splitTaskPropertyIntoDagLayers`, currently **always an equal split** — see §7 gotchas), and submit sibling batches (one per layer, for a DAG) via the shared `submitChildTaskBatch` (calls `EdgeOrchestrator.getVmsToOffload` once per batch), tracking completion/failure in an internal `PartitionState` (upload/download delay sums, `completedChildren`/`totalChildren`, `failed` flag, plus `isDag`/`remainingLayers` for the DAG path) so the **parent** task gets exactly one aggregated log entry (see `SimLogger.taskEnded`). Any sibling failure fails the whole partition/DAG (`failPartition(...)`). |
| `DefaultMobileDeviceManager` (streams, tutorial18+) | `submitTask` first checks for a `StreamTaskProperty` and routes it to `submitStream`: the stream is the ONE unit logged in the statistics (like a partitioned task's parent), tracked in a `StreamState` (`streamStateMap`); `releaseStreamLayer` builds every node of the next layer (`planStreamNode` - a plain `Task` or a `PreparedPartition`), has the orchestrator choose all their UAVs at once, works out the inter-layer relay delay with the same `getInterLayerRelayDelay` the sub-task DAG uses, and `startStreamLayer` then starts the nodes on those UAVs (`submitPlainTaskToVm` / `startPartitionedTask`, the latter also what `submitApplicationTask` now uses for a standalone partitioned request, with no preselected VMs) - minus the app's own `task_timeout`; `onStreamNodeEnded` (a `SimLogger.StreamNodeListener`, registered in `initialize()`) advances the layers, completes the stream after the last one or releases it when a node failed, and after a timeout waits for the running nodes before logging `TIMED_OUT` (`timeoutStream`). See §6.11. |
| `Task` (extends CloudSim `Cloudlet`) | Adds `submittedLocation`, `creationTime`, `type`, `mobileDeviceId`, `hostIndex`/`vmIndex`/`datacenterId`, and partition bookkeeping: `partitionChild`, `parentTaskId`, `childIndex`, `childCount`. `getQueueRam()` is the RAM (MB) the task holds on a UAV while queued/running (its app's `queue_ram` / `childCount`, see §6.10 step 6). |
| `CpuUtilizationModel_Custom` | Looks up per-app, per-tier (`EDGE_VM`/`CLOUD_VM`/`MOBILE_VM`) CPU utilization from `applications.xml` (`vm_utilization_on_*`) via `SimSettings.getTaskLookUpTable()`; `predictUtilization(vmType)` is what the non-UAV orchestrators call *before* binding a task to estimate fit. `UAVEdgeOrchestrator` (tutorial6-19) no longer uses it to admit anything (RAM does, §6.10 step 6) — only to rank UAVs by load. |
| `edge_client/mobile_processing_unit/` (`MobileServerManager`, `DefaultMobileServerManager`, `MobileHost`, `MobileVM`, `MobileVmAllocationPolicy_Custom`) | Same abstract-manager/XML-driven pattern as edge/cloud, but models the **mobile device's own** local processing tier (used when an orchestrator decides to run a task locally instead of offloading). |

### `utils/` — shared data & helpers
| Class | Role |
|---|---|
| `Location` | `(xPos, yPos, servingWlanId, placeTypeIndex)`. |
| `TaskProperty` | Immutable descriptor produced by a `LoadGeneratorModel` for one task instance: timing, size, `taskType`, `mobileDeviceId`, `partitionable`/`partitionCount` (looked up from `SimSettings` at construction time). |
| `StreamTaskProperty` (extends `TaskProperty`) | (tutorial18+) One request of a **stream** (§6.11): `getStreamIndex()` + `getNodeLayers()` (one pre-sampled `TaskProperty` per node, per layer, in dependency order). Its own `taskType` is the stream's task type (`SimSettings.getStreamTaskType`) - streams are numbered right after the applications - and its length/upload/download are only informational sums over its nodes. `DefaultMobileDeviceManager.submitTask` dispatches on `instanceof StreamTaskProperty`. |
| `SimLogger` | Singleton; buffers per-task and per-VM/location logs, writes `.log`/`.csv` files at `simStopped()`; also the destination for `addUavLocationLog(time, uavId, x, y)` → `<prefix>_UAV_LOCATIONS.log`. Scenarios with world events (tutorial19+) also call `addEventLog(line)` (one `WorldEvent.toLogLine` per event, before the run) → `<prefix>_EVENTS.log` (`index;name;start;end;x;y;radius;attractionRadius;request;services`; written only when at least one event was added, so scenarios without events produce no such file) - the heat-map video of tutorial19 draws the events from it. `addUavLocationLog(time, uavId, x, y)` is logged every `uav_location_check_interval` (tutorial20+; defaults to the users' `location_check_interval`, 0 disables it). |
| `SimUtils` | RNG (`RNG` field), `getRandomNumber`, `getEuclideanDistance`, time-diff formatting. |
| `PoissonDistr` | Poisson sampling helper used by load generators. |

## 4. Applications / tutorials — what each demonstrates

| Folder | Adds on top of the previous one |
|---|---|
| `sample_app1`..`sample_app4` | Original upstream EdgeCloudSim samples (single/two-tier, load balancing, mobility, multiple VM types). Largely superseded by `tutorial1`-`tutorial5` in this fork but kept for reference. |
| `sample_app5` | Vehicular/game-theory/multi-armed-bandit + Weka-based ML orchestrator experiments (`GameTheoryHelper`, `MultiArmedBanditHelper`, `WekaWrapper`, `Vehicular*` classes) — the most complex, semi-independent sample; treat as a separate mini-framework rather than part of the core wiring above. |
| `tutorial1` | Minimal baseline scenario (single app, `SampleMobilityModel` random walk, static edge hosts). |
| `tutorial2`..`tutorial5` | Incrementally add: mobile-device local processing tier, multiple applications, custom mobility/load-generator variants, edge-orchestrator policy variety — see each folder's `README.md` for specifics. |
| `tutorial6` | Introduces **UAV mobile edge servers** (`mobility/uav`, `edge_server/uav`, `edge_orchestrator/uav`, `network/uav`) + `ConvergingMobilityModel` (crowd-converges-on-3-areas user mobility). |
| `tutorial7` | Adds **task partitioning** on top of tutorial6 (sweeps `task_partition_policies` in `MainApp`; `applications.xml` apps carry `partitionable`/`partition_count`/`partition_strategy`). |
| `tutorial8` | Adds the **SAR (Search & Rescue) scenario**: a second fixed-size device population with its own mobility (`SARTeamMobilityModel`), its own reserved app subset (`SARAwareLoadGenerator`), sharing the device-id space with normal users via `CombinedMobilityModel`. See [/memories/repo/tutorial8_sar_scenario.md](/memories/repo/tutorial8_sar_scenario.md) for the deep-dive notes on this scenario (build/run commands, plotting scripts, the `LOCAL_FORCE` UAV policy, known pre-existing script bugs). |
| `tutorial9` | A full copy of tutorial8's wiring (same 6 Java classes, package `edu.boun.edgecloudsim.applications.tutorial9`, `APPLICATION_FOLDER = "tutorial9"`) whose `default_config.properties` sweeps **only VORONOI policy variants** (`uav_mobility_options=VORONOI,VORONOI_2,VORONOI_4`) to compare SAR priority factors under one batch run - see §6.2 and the `tutorial8_sar_scenario` memory note for how `VORONOI_<factor>` naming works. |
| `tutorial15` | A copy of tutorial14's wiring (normal users only - no SAR, centralized UAV mobility fixed to `PRIORITY_KMEANS`, same `SARAwareLoadGenerator`/`CombinedMobilityModel` structural parity) demonstrating **DAG-structured task partitioning**: `applications.xml`'s single `DAG_WORKFLOW` app sets `dag_layers=1,2,1` (1 entry sub-task -> 2 parallel -> 1 final sub-task) and `dag_partition_weights=0.1, (0.4, 0.4), 0.1`, swept against `task_partition_policies=NO,FULL,FULL_LAYERED,FULL_WEIGHTED,FULL_(0.1,(0.2,0.6),0.1),PARTITION_4` (`NO` runs it as one flat unpartitioned task; `FULL` runs the real layered DAG split EQUALLY across every sub-task regardless of layer; `FULL_LAYERED` runs the SAME real layered DAG but split equally across layers first and then equally again within each layer, via a `partition_strategy` override - see §6.3b; `FULL_WEIGHTED` runs the SAME real layered DAG but split per the app's explicit `dag_partition_weights`, via a `partition_strategy` override to `DAG_PARTITION_STRATEGY_WEIGHTED` - see §6.3d; `FULL_(<weights>)` runs the SAME real layered DAG but split per weights encoded directly in the policy name itself, ignoring the app's own `dag_partition_weights` for that run - see §6.3d point 5; `PARTITION_4` forces a flat 4-way split ignoring `dag_layers` entirely). See §6.3b/§6.3d. Users converge onto a **single meeting zone at the map center** (`CombinedMobilityModel` passes `ConvergingMobilityModel`'s new 4-arg constructor a one-entry `{500,500}` area, instead of the default 3 areas every other tutorial sharing that class still uses), and `max_number_of_mobile_devices=1000` (other tutorials in this family default to 800). |
| `tutorial16` | **Single-UAV queue study** (see §7 for the M/M/1/K reading): the same single-center user mobility and `PRIORITY_KMEANS` UAV mobility as tutorial15, but exactly ONE UAV (`edge_devices.xml`: one host, one 1-core 2500-MIPS VM) and ONE non-partitionable app (`QUEUE_TASK`). It sweeps the number of users (`min`/`max_number_of_mobile_devices`) and, like tutorial15's `task_partition_policies`, a list of **queue RAM policies**: `queue_ram_policies=QUEUE_RAM_700,QUEUE_RAM_2100,QUEUE_RAM_7000,...` in `default_config.properties` — each entry is a policy name `QUEUE_RAM_<MB>` (decimals allowed) whose value `MainApp` writes into every app's `queue_ram` for that run via `SimSettings.setQueueRam()` (applications.xml's own value is only a placeholder), so several RAM footprints land in the same plot as separate lines (same "numeric parameter encoded in the policy name" convention as `PARTITION_<N>`, §6.2 point 8). A UAV admits by RAM alone, so the VM (8000 MB) minus the service (`service_ram` 1000 MB) holds `K = floor(7000 / queue_ram)` tasks (the shipped list gives K = 10, 5, 3, 2, 1). A missing list or an entry that isn't `QUEUE_RAM_<MB>` aborts the run up front. Results go to `sim_results/tutorial16/ite<N>/SIMRESULT_<scenario>_<orchestrator>_QUEUE_RAM_<MB>_<users>DEVICES_*`. No SAR and no partitioning, so it uses the core `IdleActiveLoadGenerator` and tutorial6's `ConvergingMobilityModel` directly instead of tutorial15's `SARAwareLoadGenerator`/`CombinedMobilityModel`. With the default 1 task per user per 100 s and mean 1 s service the offered load is users/100; `deep_file_log_enabled=true` so per-task `*_SUCCESS.log`/`*_FAIL.log` and a 0.3 s `*_VM_LOAD.log` are written. `python/` is tutorial15's plotting folder copied as-is (`plot.sh` + `plotAvg*.py`), adapted only so the scenarios/legends come from `queue_ram_policies` (legend "2100 MB per task"; x axis is the number of clients). |
| `tutorial17` | Compares **service placement policies** (§6.10): which application services each UAV hosts is decided by a `ServicePlacementPolicy` swept via `service_placement_policies` in `default_config.properties` (currently `SINGLE,ALL`) instead of hard-coded per-host `service_capability` lists. `applications.xml` defines 4 otherwise-identical apps (`SERVICE_APP_0..3`, each `usage_percentage=25`), one per explicit `service_index` (0-3); `edge_devices.xml` (16 UAVs, tutorial10's 4-datacenter/4-host-each corner layout) declares no `service_capability` at all. `SINGLE` gives each UAV exactly one service (16 UAVs / 4 services = 4 UAVs per service, interleaved so every datacenter's UAVs host different services), `ALL` gives every UAV every service. `UAVEdgeOrchestrator`/`UAV.canServeTaskType()` enforce the result on every placement decision - a task whose service is hosted by no in-range, non-full UAV is rejected (`REJECTED_DUE_TO_VM_CAPACITY`). `MainApp` sweeps placement policy as the innermost loop (inside the UAV mobility option), `SIMRESULT_*` file names gain a `_<PLACEMENT>` segment after the mobility option, and the python plot lines are the placement policies (`config.py` holds the first `uav_mobility_options` entry fixed, and warns if more are listed). Users move with a plain, non-converging random walk (tutorial6's `SampleMobilityModel`, reused directly - no `ConvergingMobilityModel`/meeting zone), while `uav_mobility_options` sweeps every real `CentralizedUAVMobility` policy EXCEPT `NO`/`RANDOM`: `PRIORITY_KMEANS,APF,CAPACITY_FILL,ADAPTIVE_KMEANS` (see §6.2). No SAR, no partitioning - uses the core `IdleActiveLoadGenerator` directly, same non-SAR structure as tutorial16. |
| `tutorial18` | tutorial17's service-placement scenario (same random-walk users, 16-UAV `edge_devices.xml`, `SINGLE,ALL` placement sweep, centralized UAV mobility) plus **streams** (§6.11). Takes a 6th `MainApp` argument, `streams.xml` (`runner.sh`/`run_scenarios.sh`/`simulation.list` carry it as a 4th `;` field). `applications.xml`: `SERVICE_APP_0` (plain, `usage_percentage` 20, with its own `task_timeout` that only applies standalone), `SERVICE_APP_1` (`usage_percentage` 20 and itself a `dag_layers=1,2,1` DAG of sub-tasks, so it runs as that DAG both alone and as a stream node), `SERVICE_APP_2`/`SERVICE_APP_3` (`usage_percentage` 0 - stream nodes only). `streams.xml`: `SURVEILLANCE_STREAM` (30%, `1,2,1`: `SERVICE_APP_0, (SERVICE_APP_1, SERVICE_APP_2), SERVICE_APP_3`, own 20 s timeout, 60 s active / 30 s idle) and `MONITORING_STREAM` (30%, `1,1`, no timeout, always active); applications' 40% + streams' 60% = 100. Uses `IdleActiveStreamLoadGenerator`. Statistics gain one `<STREAM_NAME>_GENERIC.log` per stream next to the per-app ones (only apps/streams with `usage_percentage` > 0 get a file, so the stream-only `SERVICE_APP_2/3` have none), `ALL_APPS_GENERIC.log` aggregates ONLY the applications requested on their own and `ALL_STREAMS_GENERIC.log` only the streams (§6.11 point 4). `python/` is tutorial17's plotting folder made group-aware: every plot is produced twice, into `<output>/applications/` (the overall `ALL_APPS` plot + one per standalone application) and `<output>/streams/` (overall `ALL_STREAMS` + one per stream) - see `config.get_plot_groups()`; applications that are only stream nodes get no application plots, and a stream's nodes never count in the application plots. |
| `tutorial19` | **Service-aware UAV mobility under world events** (§6.12): compares the service-blind `PRIORITY_KMEANS` baseline with `SERVICE_KMEANS`, `SERVICE_APF` and `SERVICE_CAPACITY_FILL` (`uav_mobility_options`; `service_placement_policies=SINGLE` - each of the 16 UAVs hosts ONE of 4 services, so where a UAV is matters). Built from tutorial18 (`streams.xml`, `IdleActiveStreamLoadGenerator` base) with a 7th `MainApp` argument, `events.xml` (`runner.sh`/`run_scenarios.sh`/`simulation.list` carry it as a 5th `;` field; `plot.sh` copies it to its event's results folder). A tutorial can have several events files (`events*.xml`): the whole tutorial is run once for each, with the results kept in a folder named after the file in `config/event_names.properties` (§6.12 point 3). Users do not request in their own time: `event_requests_only=true` makes them request ONLY while inside the radius of an active **world event**, and only that event's request; `event_gather=true` makes the crowd walk to the events. `events.xml` lists 7 events, one `<event>` each (radius 100 m, attraction radius 450 m, participation 50%, 200-1800 s, overlapping in time, far apart, each asking for a different set of services: `CONCERT`→`VIDEO_APP`, `WILDFIRE`→`FIRE_STREAM`, `ACCIDENT`→`TRAFFIC_STREAM`, `MATCH`→`BROADCAST_STREAM`, `FLOOD`→`DETECT_APP`, `PARADE`→`MAP_APP`, `STORM`→`RESCUE_STREAM`). `EventMobilityModel` (users) and `EventLoadGenerator` (requests) implement the events; `applications.xml` has 4 identical-workload applications, one per service; `streams.xml` has 4 streams (`RESCUE_STREAM` `1,2,1`, `FIRE_STREAM` `1,2`, `TRAFFIC_STREAM` `1,1`, `BROADCAST_STREAM` `2`) needing 2-4 services at once. Their `usage_percentage` etc. only matter when `event_requests_only=false` (they are then the users' normal pattern, adding up to 100, and the events' requests come on top). Writes `_EVENTS.log`. `python/` is tutorial18's group-aware plotting folder with one line per MOBILITY policy (instead of per placement policy), `plotTaskFailureReason.py` enabled (VM capacity - which also counts "no in-range UAV hosts the service" - and bandwidth) and `plotUserLocationHeatmapVideo.py` rewritten: it draws the events from `EVENTS.log` (solid circle = request radius, dashed = attraction radius, label with the request and the number of users inside), colors every UAV by the service it hosts, and shows under the map a timeline of the events (a colored symbol on a vertical line at each event's start, and a dot moving with the video's time). |
| `tutorial20` | **Searcher UAVs & grid mobility** (§6.13), the first step of the combined experiments: a 16-UAV swarm whose `edge_devices.xml` has 4 SEARCHER UAVs (`<role>SEARCHER</role>`: weaker Jetson Orin Nano 8GB-class compute/RAM, but `<speed>` 30 m/s, `<altitude>` 100 m, `<sensing_radius>` 70 m and `<communication_radius>` 300 m; they serve no user and host no service) and 12 compute UAVs (the "computer" UAVs: the Jetson Orin NX 16GB of tutorial19's file, default 15 m/s, `<altitude>` 50 m, `<service_radius>` 120 m, `<communication_radius>` 300 m). `uav_mobility_options=SEARCHER_GRID` (`SwarmUAVMobility`/`SearcherGrid`): the map is cut into `searcher_grid_cells=4` quadrants with one searcher flying a circle in each - top-left starts at its east-most point flying clockwise, top-right at its west-most point flying counter-clockwise, the bottom two mirror the top two - each as big as its cell allows (`searcher_circle_radius`, default the biggest fit: 130 m with a 120 m margin from the cell's borders, lap 27.2 s), independent of the communication radius: neighbours pass each other next to the border they share once a lap (240 m apart), are within the communication radius (300 m) of each other for 22% of it, then move apart to cover their cells. The searchers sense ~46% of the map at some moment (hole in the middle of each cell, the borders and corners never). The compute UAVs move by `compute_uav_mobility_policy=LOCAL_FORCE` (`SwarmUAVMobility`/`LocalForcePolicy`): each follows the users within its 120 m service radius and is pushed away by the compute UAVs it knows (`local_force_repulsion_gain=250000`) - only those within the 300 m link radius, no cloud - and never sees a searcher; `SwarmUAVMobility.assignMission` is the hook for sending them to an event later. Users and requests are tutorial8's basics (random-walk users, `TEXT_MESSAGE` 70% / `PHOTO_MESSAGE` 30%, hosted on every compute UAV by `service_placement_policies=ALL`; heavier services such as LLM layers come later with service placement), `IdleActiveLoadGenerator`, 5 `MainApp` arguments; no task partitioning, SAR users or events yet. `uav_location_check_interval` logs the UAV positions every second; `python/` is tutorial17's plotting folder plus the mobility checks `plotSearcherTrajectories.py` (paths + neighbour distances vs communication radius), `plotSearcherCoverageHeatmap.py` (share of the run each point is in sensing range of a searcher, and the wait between visits) and a rewritten `plotUserLocationHeatmapVideo.py` (users' heat map + searcher circles + neighbour links, 1 frame per second) - see §6.13 point 5. |

Each tutorial folder has its own `MainApp` (sweep loop over device counts / scenarios /
orchestrator policies / [task-partition policies] / [UAV mobility options]) and its own
`SampleScenarioFactory` wiring — **copy the nearest existing tutorial** when starting a
new experiment rather than editing core classes in place.

## 5. Config files reference

Each tutorial's `scripts/tutorialN/config/` has three files (four from tutorial18 on: see `streams.xml` below; five in tutorial19: see `events.xml`), all parsed by `SimSettings.initialize(...)`:

- **`default_config.properties`** — flat key=value. Comma-separated values become sweep
  axes in `MainApp` (e.g. `orchestrator_policies`, `simulation_scenarios`,
  `task_partition_policies` [tutorial7+], `uav_mobility_options` [tutorial6+],
  `queue_ram_policies` [tutorial16 - `QUEUE_RAM_<MB>` entries, see §4],
  `service_placement_policies` [tutorial17 - `SINGLE`/`ALL`, see §6.10; defaults to `ALL`]). New scalar
  knobs (like tutorial8's `sar_*` keys) should default to a harmless value (0/empty) so
  older tutorials that don't set them are unaffected — see `SimSettings` SAR fields for
  the pattern. World-event / service-aware-mobility knobs (tutorial19+, all default to a
  value that changes nothing - see §6.12): `event_requests_only` (default `false`: users
  request ONLY inside an event's radius, and only its request), `event_gather` (default
  `false`: users within an event's attraction radius may walk to it), `event_gather_speed`
  (m/s, default 5), `service_demand_window` (seconds of past requests the service-aware UAV
  policies react to, default 60) and `service_demand_lookahead` (seconds of FUTURE requests they
  may also see - an oracle, default 0). The knobs only take effect in a scenario whose
  mobility model / load generator implements them (tutorial19's `EventMobilityModel` /
  `EventLoadGenerator`); `uav_mobility_options` may name the service-aware policies.
  UAV link congestion (`SimSettings`, off unless set): `network_congestion` (`OFF` default /
  `LOSS_PENALTY`), `link_load_window` (s, default 5), `link_loss_max` (default 0.5, in [0, 1)),
  `link_loss_exponent` (default 2) - see the `UAVNetworkModel` row of §3.
  Searcher-UAV knobs (tutorial20+, see §6.13): `searcher_grid_cells` (default 4, the only supported
  value), `searcher_border_margin` (m, default 10 in the code, 120 in tutorial20; above 0 and at most half the
  communication radius: how far a searcher's circle stays from the borders of its cell - neighbours pass each other
  twice that far apart), `searcher_circle_radius` (m, default 0 = the biggest
  circle that fits the cell, `cell size / 2 - margin`), `compute_uav_mobility_policy` (`NO`, the default, or `LOCAL_FORCE`: how the
  compute UAVs move, tutorial20 uses `LOCAL_FORCE`), `local_force_repulsion_gain` (default 20000 = `BasicUAVMobility`'s, tutorial20: 250000;
  how hard compute UAVs push each other away - see §6.13 point 6) and `uav_location_check_interval` (minutes, default = `location_check_interval`:
  how often the UAV positions are logged; 0 disables it). `uav_mobility_options=SEARCHER_GRID` moves the searchers, and
  `uav_mobility_interval` (seconds, must be above 0) is how often the searchers and the compute UAVs move.
- **`applications.xml`** — one `<application name="...">` per task type, parsed into
  `SimSettings.getTaskLookUpTable()` (a `double[appIndex][columnIndex]` table). Columns
  (mandatory): `usage_percentage`, `prob_cloud_selection`, `poisson_interarrival`,
  `delay_sensitivity`, `active_period`, `idle_period`, `data_upload`, `data_download`,
  `task_length`, `required_core`; optional: `vm_utilization_on_edge/cloud/mobile`.
  Optional partitioning tags (tutorial7+): `partitionable`, `partition_count`,
  `partition_strategy` (`EQUAL` is the only value a *flat* partitioned task's split ever
  reads - still unimplemented there, see §7; a *DAG* task's split additionally supports
  `SimSettings.DAG_PARTITION_STRATEGY_LAYER_EQUAL` - see §6.3b). Optional DAG tag
  (tutorial15+): `dag_layers` (comma list, e.g. `1,3,2,1` — number of parallel sub-tasks
  per layer, in dependency order); when present it implies `partitionable=true` and
  overrides `partition_count` with the sum of every layer — see §6.3b. Optional
  `task_timeout` (seconds, per-app — different apps can have different urgency):
  `<=0`/absent (the default) disables hard task-timeout cancellation for that app
  entirely — see §6.9. Optional `service_index` (integer, tutorial17+): the label an
  edge host's `edge_devices.xml` `service_capability` list references to restrict a UAV
  to this app — defaults to the app's own 0-based position in this file (the same value
  as `Task.getTaskType()`/`SimSettings.getTaskServiceIndex()`) when absent — see §6.10.
  UAV RAM costs in MB: `service_ram` (spent once on every UAV that hosts this app's service —
  apps sharing a `service_index` must declare the same value) and `queue_ram` (held by every
  task of this app while it is queued or running on a UAV). Both default to 0 when absent, but
  every scenario that uses `UAVEdgeOrchestrator` (tutorial6-19) **requires `queue_ram` > 0 on
  every application** and refuses to start otherwise — see §6.10 step 6. The values shipped with
  tutorial6-19 follow how heavy each app is and are the same wherever an app appears.
- **`edge_devices.xml`** — `<datacenter>` → `<host>` → `<VM>` hierarchy consumed by
  `DefaultEdgeServerManager`/`DefaultCloudServerManager` to build CloudSim
  hosts/VMs, plus per-datacenter `Location`/place-type/attractiveness info consumed by
  mobility models. Optional per-`<host>` tag (tutorial17+, UAV scenarios only):
  `service_capability` (comma list of `service_index` values, e.g. `0,2`) restricts that
  host's UAV to running only the listed app(s) — absent/empty (the default) leaves the
  UAV UNRESTRICTED (can run every app), preserving the original behavior for every
  edge_devices.xml that doesn't set it. A scenario that computes capabilities with a
  `ServicePlacementPolicy` (tutorial17) ignores this tag — see §6.10. Further optional per-`<host>` tags
  (tutorial20+, UAV scenarios only; whole numbers above 0 except `role`): `role` (`SEARCHER` or `WORKER`, the
  default - a searcher serves no user and hosts no service), `speed` (m/s, default 15), `service_radius` (m, how far
  the UAV reaches a user, default 100), `communication_radius` (m, how far it reaches another UAV, default the service
  radius), `sensing_radius` (m, how far it detects events, default 0 = nothing) and `altitude` (m, informational) of
  that host's UAV - see §6.13.
- **`streams.xml`** (optional, tutorial18+; passed to the 4-argument `SimSettings.initialize`,
  parsed AFTER `applications.xml` since nodes refer to applications by name) — one
  `<stream name="...">` per stream, with only the fields a stream needs: mandatory
  `usage_percentage`, `poisson_interarrival`, `active_period`, `idle_period`, `dag_layers`
  (`1,2,1`), `dag_services` (the application of each node, per layer: a bare name for a
  one-node layer, a parenthesized list for a wider one - `SERVICE_APP_0, (SERVICE_APP_1,
  SERVICE_APP_2), SERVICE_APP_3`; the same grammar as `dag_partition_weights`); optional
  `task_timeout` (seconds, soft, for the whole stream). A stream's name must be unique across
  streams AND applications (it names the `<name>_GENERIC.log` file). Parse errors (unknown
  application, layer/node count mismatch, ...) terminate the simulation with a message.
  See §6.11.
- **`events.xml`** (tutorial19+; NOT parsed by `SimSettings` - the scenario's `MainApp` passes it
  to `events/WorldEventLoader` after `SimSettings.initialize`) - one `<event name="...">` per world
  event that will happen, listed explicitly: mandatory `start_time`, `end_time` (simulation
  seconds), `x_pos`, `y_pos`, `radius` (m; users inside request while it is active), `request` (an
  application or stream NAME) and `poisson_interarrival` (mean seconds between one user's requests
  inside); optional `attraction_radius` (m, at least `radius`, default `radius`: users within it
  when the event starts may walk to it with `event_gather`) and `participation` ([0,1], default 1:
  the share of those users that go). There can be several such files in a tutorial's `config/`
  (`events.xml`, `events_<anything>.xml`): the whole tutorial is run once for each, and each run
  keeps its results in a folder named after its file in the root
  `config/event_names.properties` (`tutorial19.events_storm=StormSeason`; see `events/EventsFiles`).
  See §6.12.

## 6. Cookbook — "How do I add a new ___?"

For every item, **start from the closest existing tutorial's classes** (usually
`tutorial8` for anything UAV/SAR/partitioning-related) and copy-paste-rename rather than
modifying shared/core classes, unless the feature is generic enough to belong in `core`/
abstract base classes.

### 6.1 New mobility policy for *normal mobile users*
1. Create a class extending `mobility.MobilityModel` (e.g. under
   `applications/tutorialN/`, following `ConvergingMobilityModel`'s pattern), implementing
   `initialize()` and `getLocation(deviceId, time)`.
2. Wire it in your scenario's `ScenarioFactory.getMobilityModel()`.
3. If it needs new config (assignment policy name, speeds, radii, ...), add
   properties/getters to `SimSettings` (default to a value that doesn't break other
   scenarios) and read them in the `properties` file.
4. If users should be logged/plotted, no extra work needed — `SimManager`'s
   `GET_LOAD_LOG`/location logging already iterates `0..numOfMobileDevice-1` generically.

### 6.2 New mobility policy for *UAVs / mobile edge servers*
1. Add a new case to `mobility.uav.BasicUAVMobility.processMoveEvent`'s `switch`
   (preferred, keeps all policies in one place and reuses `allUavs`/bounds-clamping), OR
   write a whole new `UAVMobilityModel` subclass if the policy needs fundamentally
   different state/events.
2. Register the new policy name string in the relevant tutorial's
   `default_config.properties` (`uav_mobility_options=...`).
3. If you build/maintain Python plotting for it: `scripts/tutorial8/python/config.py`'s
   `scenario_types`/`legends`/`colors`/`*_markers` lists are the single source other
   tutorial8 plot scripts (including `plotUserLocationHeatmapVideo.py`) derive from — add
   the new policy there. **The MATLAB scripts under `scripts/tutorialN/matlab` are NOT
   wired to the UAV-mobility axis at all** (pre-existing gap) — don't assume they pick up
   new policies automatically.
4. Remember `UAV.SERVICE_RADIUS` and `BasicUAVMobility`'s `COORDINATION_RADIUS`/
   `REPULSION_GAIN` are currently hardcoded/private constants, not per-policy config.
5. `VORONOI` is the reference example of a policy that recomputes global partitioning
   per-UAV from `allUavs` each move event (O(numUAVs) per user) rather than using a fixed
   `SERVICE_RADIUS` cutoff — copy it if a new policy needs full-coverage partitioning
   instead of a local reaction radius.
6. If the policy averages/partitions user positions, skip devices where
   `MobilityModel.isActive(deviceId, time)` is false (see §6.5) so a staged
   subpopulation can't be mistaken for real, present users.
   A CENTRALIZED policy that must know WHICH service is wanted where (not just where the
   users are) should instead take its demand from `ServiceDemandTracker` - see §6.12.
7. `scripts/tutorial8/python/plotGenericLine.py`'s `plot_generic_line` saves figures as
   `<metric_name>_<app_type>.pdf` (pass a short PascalCase `metric_name`, e.g.
   `'FailedTask'`) rather than `<row_offset>_<column_offset>_<app_type>.pdf` — always pass
   `metric_name` from new caller scripts so filenames stay descriptive.
8. **Encoding a numeric parameter in the policy name itself** (rather than a single global
   scalar config) is how tutorial9 sweeps several SAR priority factors in one run: policy
   names matching `BasicUAVMobility.isVoronoiPolicy(name)` (`"VORONOI"` or
   `"VORONOI_<factor>"`, e.g. `"VORONOI_2"`) all route to the *same* VORONOI branch in
   `processMoveEvent` (the factor never affects the algorithm itself, only
   `MobilityModel.getPriority(...)`'s weighting - see §6.5); `SampleScenarioFactory.
   getMobilityModel()` calls `BasicUAVMobility.parseExplicitPriorityFactor(name)` to
   extract the override (`null` for bare `"VORONOI"`, which then falls back to the
   configured `sar_priority_factor`). Copy this pattern (parse-suffix-from-policy-name,
   fall back to a scalar config default) for any new UAV policy that needs a per-sweep-
   entry numeric knob without a new Java class per value.

### 6.3 New task-partitioning policy/strategy
Current state (important gotcha): `task_partition_policies` in `.properties` is mostly a
**binary NO / not-NO switch** — `SimSettings.isTaskPartitionable(taskType)` returns
`false` for policy `"NO"`, `true` if a partition-count override is active (see
`setPartitionCountOverride`/tutorial14's `PARTITION_<N>` policies, which force
partitioning regardless of `applications.xml`), and otherwise just returns the per-app
`partitionable` flag from `applications.xml`. `partition_strategy`
is parsed and stored (`SimSettings.getTaskPartitionStrategy`), and read via a per-run
override (`setTaskPartitionStrategyOverride`/tutorial15's `FULL_LAYERED` policy) for the
*DAG* split path (`DefaultMobileDeviceManager.splitTaskPropertyIntoDagLayers` - see
§6.3b) — but the *flat* split path (`splitTaskProperty`) still always does an equal
split regardless of `partition_strategy`. To add a *real* new flat-split strategy:
1. Add the new strategy name as a case somewhere `DefaultMobileDeviceManager.
   splitTaskProperty(...)` builds `lengthParts`/`uploadParts`/`downloadParts` — branch on
   `SimSettings.getInstance().getTaskPartitionStrategy(taskType)` instead of always
   calling the equal-split `splitValue(...)`.
2. If the policy should affect *how many* children (not just how work is divided),
   extend `SimSettings.getTaskPartitionPolicy()`/`getTaskPartitionCount` to branch on the
   current policy string further (see tutorial14's `PARTITION_<N>` naming convention).
3. If sibling sub-tasks need coordinated placement, that's already supported via
   `EdgeOrchestrator.getVmsToOffload(List<Task>, deviceId)` — override it (see
   `UAVEdgeOrchestrator`) rather than re-deriving batch-aware placement.
4. Register the new policy name in `task_partition_policies=...` in the tutorial's
   `default_config.properties` (only meaningful from tutorial7 onward, where `MainApp`
   sweeps this axis and calls `SS.setTaskPartitionPolicy(...)`).

### 6.3b New DAG-structured partitioned task (tutorial15 pattern)
A DAG task is a partitioned task whose children are grouped into dependent **layers**
instead of one flat, mutually independent batch: layer L only starts once every sub-task
in layer L-1 has completed; sub-tasks within the same layer run in parallel (no
dependencies from 2+ layers back - a "simple" DAG).
1. **Data/config**: add `<dag_layers>L0,L1,...</dag_layers>` to the app's
   `applications.xml` block (e.g. `1,2,1`) — `SimSettings.parseApplicationsXML` parses
   it into `taskDagLayers[i]` (per-layer sub-task counts), forces `taskPartitionable[i] =
   true`, and overrides `taskPartitionCount[i]` with the sum across every layer. Read back
   via `SimSettings.isTaskDag(taskType)`/`getTaskDagLayers(taskType)`. Do not also set
   `partitionable`/`partition_count` on a DAG app — `dag_layers` takes precedence.
2. **Runtime**: `DefaultMobileDeviceManager.submitTask` checks
   `SimSettings.isTaskDag(taskType)` (only reachable when `isPartitionable()` is also
   true) and routes to `submitDagTask` instead of `submitPartitionableTask`.
   `submitDagTask` splits the task's total length/upload/download EQUALLY across every
   sub-task in every layer (`splitTaskPropertyIntoDagLayers` — same EQUAL-split
   convention as the flat path's `splitTaskProperty`), then submits only the FIRST
   layer via the shared `submitChildTaskBatch` helper (VM selection + upload start, also
   used by the flat path). `PartitionState` gained `isDag`/`totalDagChildCount`/
   `remainingLayers` fields; every sibling in the running layer still completes through
   the ordinary per-child upload → execute → download → `RESPONSE_RECEIVED_BY_MOBILE_
   DEVICE` lifecycle, but that event handler now checks
   `partitionState.remainingLayers` once the running layer's `completedChildren` reaches
   `totalChildren` — if non-empty, it pops and submits the next layer (via
   `buildChildTasks` + `submitChildTaskBatch` again); only once every layer is exhausted
   does it finalize the parent task (`taskEnded`) exactly like the flat path. A failure in
   any sub-task (VM capacity/bandwidth/mobility) fails the whole DAG immediately
   (`failPartition`), same semantics as flat partitioning — there is no partial-DAG
   success.
3. `task.getChildCount()` (read by `CpuUtilizationModel_Custom` to divide
   `vm_utilization_on_*` per sub-task, and by `Task.getQueueRam()` to divide `queue_ram`) is set to the DAG's TOTAL sub-task count across
   every layer for every child, regardless of which layer it's in — so e.g. `dag_layers=
   1,2,1` (4 total) divides the raw utilization and the queue RAM by 4 for every sub-task, exactly as a
   flat 4-way partition would.
4. `task_partition_policies=NO` still disables partitioning entirely for a DAG app too
   (`isTaskPartitionable` returns `false` before `isTaskDag` is ever consulted) — the task
   runs as one big non-partitioned Cloudlet, same NO/not-NO switch as flat partitioning
   (see §6.3's gotcha).
5. **Two interchangeable split strategies** control HOW `splitTaskPropertyIntoDagLayers`
   divides the task's total length/upload/download, selected by
   `SimSettings.getTaskPartitionStrategy(taskType)` (applications.xml's own
   `partition_strategy` value, or a per-run override — see below):
   - `"EQUAL"` (the default/only value anything sets in `applications.xml`): splits the
     total equally across every sub-task in the WHOLE DAG regardless of layer — a
     sub-task in a 1-wide layer gets the same share as one in a 3-wide layer.
   - `SimSettings.DAG_PARTITION_STRATEGY_LAYER_EQUAL` (`"LAYER_EQUAL"`): splits the total
     equally across LAYERS first, then splits each layer's own share equally again
     across that layer's sub-tasks (`splitTaskPropertyIntoDagLayersByLayerThenSubtask`) —
     a sub-task in a narrower layer gets a bigger individual share than one in a wider
     layer, since every layer (not every sub-task) gets an equal cut of the total.
   `tutorial15` demonstrates sweeping between the two WITHOUT editing `applications.xml`
   per run, via a `setTaskPartitionStrategyOverride(String)`/`currentTaskPartitionStrategyOverride`
   mechanism on `SimSettings` (same override-then-fallback-to-XML convention as
   `setPartitionCountOverride`): `MainApp`'s `FULL_LAYERED` policy entry calls
   `SS.setTaskPartitionStrategyOverride(SimSettings.DAG_PARTITION_STRATEGY_LAYER_EQUAL)`
   (every other policy clears it with `null`, falling back to the app's own `EQUAL`). Copy
   this override pattern for any further DAG split strategy that should be sweepable
   per-run rather than baked into one fixed `applications.xml` value.

### 6.3c DAG inter-layer (UAV relay) delay (tutorial15)
Simulates the network cost of relaying a finished DAG layer's output data to wherever
the next layer executes, so layer transitions aren't instantaneous.
1. **Config**: `uav_bandwidth=<Mbps>` in `default_config.properties` (same Mbps-in/
   Kbps-stored convention as `wlan_bandwidth`/`wan_bandwidth`/`gsm_bandwidth`) — parsed
   into `SimSettings.BANDWITH_UAV`, read via `getUavBandwidth()`. `<=0` (including the
   default when the key is absent) disables the delay entirely (treated as 0/
   instantaneous).
2. **Formula**: `NetworkModel.getInterLayerDelay(dataSizeKB, bandwidthKbps)` is a
   concrete (non-abstract) method on the base class — deliberately simple
   (`dataSizeKB * 8 / bandwidthKbps`, no queueing) and isolated in one place so it can be
   swapped for a more realistic model later without touching call sites.
3. **Runtime**: only the output that actually has to change UAV is relayed. `PartitionState`
   gained `currentLayerOutputKbByHost` (UAV host id → KB), which accumulates every
   sub-task's `getCloudletOutputSize()` under the UAV it ran on (`getAssociatedHostId()`)
   as the running layer's children complete (cleared in `submitChildTaskBatch`, i.e. at the
   start of each layer). Once a layer finishes, the handler builds the next layer's
   children and **selects their UAVs/VMs right away** (`getVmsToOffload`; the choice is
   carried to `submitChildTaskBatch` via `PendingLayerSubmission.selectedVMs`), then
   `getInterLayerRelayDelay` works out the delay: for every distinct destination UAV the
   next layer runs on, the layer's output produced on the *other* UAVs goes through
   `getInterLayerDelay(remoteKB, getUavBandwidth())`; destinations receive in parallel, so
   the delay is the slowest one, and it is **0 when everything already sits on the
   destination UAV(s)** (e.g. a single-UAV scenario never pays it). A positive delay is
   logged (`SimLogger.addInterLayerDelay`); either way a `SUBMIT_NEXT_DAG_LAYER` event is
   scheduled after that delay (rather than submitting synchronously) — the handler
   re-checks `partitionStateMap`/`partitionState.failed` before submitting, so a failure
   during the relay delay still correctly discards the remaining layers.
4. **Logging**: new `NETWORK_DELAY_TYPES.UAV_DELAY`, accumulated per-task in
   `LogItem.uavDelay` (via `addUavDelay`, `+=` not overwrite, since a DAG can have
   multiple layer transitions) and folded into `LogItem.getNetworkDelay()`'s total — so it
   counts toward "overall network delay" automatically. Separately plottable via
   `SimLogger`'s `uavDelay`/`uavUsage` arrays: averaged into the console summary line
   ("UAV delay: ...") and appended as a TRAILING field on `genericResult5`'s CSV line
   (existing column positions for other tutorials are untouched).

### 6.3d Explicit per-node DAG partition weights (`dag_partition_weights`)
Lets a DAG app give each node of each layer an explicit fraction of the task's total
length/upload/download, instead of an even EQUAL/LAYER_EQUAL split (§6.3b).
1. **Config**: `<dag_partition_weights>` in `applications.xml`, e.g. for a
   `dag_layers=1,2,1` app: `0.1, (0.4, 0.4), 0.1` — a layer with exactly one node is a
   bare number; a layer with 2+ nodes MUST be parenthesized with exactly that many
   comma-separated values, in the same per-layer order as `dag_layers`. Requires
   `dag_layers` to also be set (error otherwise). Every value across the WHOLE dag must
   sum to 1.0 (checked at parse time, small epsilon tolerance) and every individual
   value must be positive — `SimSettings.parseDagPartitionWeights()` throws
   `IllegalArgumentException` (caught by `parseApplicationsXML`'s try/catch, which
   terminates the simulation with a clear message) on any mismatch: wrong layer count,
   wrong per-layer node count, non-positive value, or sum != 1.0. Optional — omitting the
   tag leaves an app's existing `partition_strategy` (EQUAL/LAYER_EQUAL) behavior
   unchanged.
2. **Precedence (strategy-gated, not automatic)**: the weights are only CONSULTED when
   `SimSettings.getTaskPartitionStrategy(taskType)` (the app's own `partition_strategy`,
   or a per-run override) resolves to `SimSettings.DAG_PARTITION_STRATEGY_WEIGHTED`
   (`"WEIGHTED"`) — `DefaultMobileDeviceManager.splitTaskPropertyIntoDagLayers` checks the
   strategy string first, dispatching to `splitTaskPropertyIntoDagLayersByWeight` only in
   that case (throwing `IllegalStateException` if that strategy is selected but the app
   defines no `dag_partition_weights`). An app can therefore define
   `dag_partition_weights` WITHOUT changing its existing `EQUAL`/`LAYER_EQUAL` runs —
   tutorial15 demonstrates this via a third `"FULL_WEIGHTED"` policy (alongside `"FULL"`/
   `"FULL_LAYERED"`) that overrides the strategy to `DAG_PARTITION_STRATEGY_WEIGHTED` for
   that one sweep entry only — see `MainApp.FULL_WEIGHTED_POLICY` /
   `setTaskPartitionStrategyOverride()`; `"FULL"`/`"FULL_LAYERED"` are completely
   unaffected by `DAG_WORKFLOW` also defining `dag_partition_weights`.
3. **Split mechanism**: `splitTaskPropertyIntoDagLayersByWeight` flattens the per-layer
   weights (in dependency order) into one list and splits the task's total length/
   upload/download in a single shot via `splitValueByWeights` — each part is
   `floor(total * weight)`, then any leftover units lost to flooring are handed out one
   at a time to the parts with the largest fractional remainder first (largest-remainder
   / Hare-Niemeyer apportionment), exactly conserving the original total (same
   exact-total guarantee as the EQUAL/LAYER_EQUAL strategies' `splitValue`).
4. Smoke-tested: valid weights (`0.1, (0.4, 0.4), 0.1`) produce exactly proportional
   per-node lengths (verified via temporary debug instrumentation, e.g. task total 10203
   -> parts `[1020, 5102, 3061, 1020]`, summing back to 10203 exactly); an invalid sum
   (1.1) and a wrong per-layer node count both cleanly terminate the simulation with a
   descriptive `IllegalArgumentException` instead of a silent miscalculation or crash.
   tutorial15's `DAG_WORKFLOW` now sets `dag_partition_weights` live (`0.1, (0.4, 0.4),
   0.1`) and sweeps `task_partition_policies=NO,FULL,FULL_LAYERED,FULL_WEIGHTED,
   FULL_(0.1,(0.2,0.6),0.1),PARTITION_4` — confirmed `FULL`/`FULL_LAYERED` are numerically
   unaffected (only statistical run-to-run noise from independent sampling) and
   `FULL_WEIGHTED`/`FULL_(...)` both run end-to-end with no exceptions.
5. **Policy-name-encoded weights override** (`"FULL_(<weights>)"`, e.g.
   `"FULL_(0.1,(0.2,0.6),0.1)"`): same "encode a parameter in the policy name"
   convention as `PARTITION_<N>`/tutorial9's `VORONOI_<factor>` (§6.2 point 8) — lets a
   sweep entry supply its OWN weight values directly, instead of only ever reading the
   app's applications.xml `dag_partition_weights`. `SimSettings.
   setTaskPartitionWeightsOverride(String)` stores the raw weights text (same syntax as
   the XML tag) and EAGERLY validates it (right when the override is set, against every
   currently DAG-enabled task type) — this is deliberately NOT lazy, so a malformed
   override fails immediately at sweep-entry setup with a clear `IllegalArgumentException`,
   rather than only once a DAG task happens to be submitted deep into a run.
   `DefaultMobileDeviceManager.splitTaskPropertyIntoDagLayers`'s `WEIGHTED` branch checks
   `SimSettings.isTaskPartitionWeightsOverrideActive()` FIRST — if active, uses
   `getTaskPartitionWeightsOverride(taskType)` instead of the app's own
   `getTaskDagPartitionWeights(taskType)`. Because `task_partition_policies` itself is a
   comma-separated list, and a weights spec contains its own commas/parens,
   `SimSettings` now splits that property with a paren-aware top-level tokenizer
   (`splitTopLevelCommaList()`, shared with `parseDagPartitionWeights()`) instead of a
   naive `.split(",")`, so an entry like `"FULL_(0.1,(0.2,0.6),0.1)"` survives as ONE
   policy string. tutorial15's `MainApp` detects this via a `"FULL_("`-prefix/`")`-suffix
   check (`FULL_WEIGHTED_PREFIX`), extracts the inner text, and calls both
   `setTaskPartitionStrategyOverride(DAG_PARTITION_STRATEGY_WEIGHTED)` and
   `setTaskPartitionWeightsOverride(innerText)` for that one sweep entry — every other
   policy clears both overrides. Smoke-tested: the override's weights
   (`[0.1, 0.2, 0.6, 0.1]`) were confirmed (via temporary debug instrumentation) to be
   used instead of the app's own XML weights (`[0.1, 0.4, 0.4, 0.1]`, used unchanged by
   `"FULL_WEIGHTED"` in the same run); a bad-sum and a wrong-node-count override both
   correctly aborted immediately with a descriptive error.

### 6.4 New task/application type
1. Add an `<application name="...">` block to `applications.xml` with the mandatory
   fields (see §5); optionally `partitionable`/`partition_count`/`partition_strategy`.
2. Nothing else in Java needs to change for a "normal" app — `IdleActiveLoadGenerator`
   picks it up automatically via `SimSettings.getTaskLookUpTable()`. Only write a custom
   `LoadGeneratorModel` if the new app needs bespoke arrival semantics (see §6.5's
   `SARAwareLoadGenerator` pattern) or a custom `CpuUtilizationModel`/orchestrator logic if
   it needs non-standard resource behavior.
3. If the app is meant to be reserved for a specific device subpopulation (like SAR), see
   §6.5.

### 6.5 New user type / device subpopulation (the "SAR" pattern)
Follow `applications/tutorial8`'s three-file pattern exactly:
1. **Mobility**: write a `MobilityModel` for the new population (own movement rules,
   entry/staging behavior if it joins later), then a `Combined*MobilityModel` that owns
   both sub-models and dispatches `getLocation(deviceId, time)` by splitting the
   `deviceId` range (`[0, numPopulationA)` → model A, `[numPopulationA, total)` → model
   B, offsetting the id before delegating). This is what lets every other subsystem (UAV
   tracking, network delay, logging) treat the whole thing as "just more device ids" with
   zero changes elsewhere.
2. **Load generation**: write a `LoadGeneratorModel` that restricts each population to its
   own reserved subset of `applications.xml` entries (matched by name, e.g. a
   `..._application_names` comma-list config key) and normalizes `usage_percentage`
   independently per subset. Gate task generation start time per population if it should
   enter later (compare `CloudSim.clock()`/task start time against an entry-time config
   value).
3. **Config**: add population size / entry-time / behavior knobs to `SimSettings`,
   defaulting to 0/empty so other tutorials are unaffected (copy the `SAR_*` fields
   exactly).
4. **`MainApp` / `ScenarioFactory`**: compute
   `totalNumOfMobileDevices = sweptPopulationCount + newPopulationCount` and pass that
   total to `SimManager` (so UAV tracking/logging, which iterate
   `0..numOfMobileDevice-1`, cover everyone), but pass the two counts **separately** into
   your `ScenarioFactory`/`LoadGeneratorModel`/`CombinedMobilityModel` constructors so
   each can compute its own id-range split.
5. Everything downstream (network model, orchestrator, UAV mobility, logging) needs **no
   changes** as long as it only ever asks `SimManager.getInstance().getMobilityModel()
   .getLocation(deviceId, time)` / iterates `0..numOfMobileDevice-1` generically — don't
   special-case the new population id range anywhere outside the mobility/load-generator
   layer.

### 6.6 New edge-orchestrator (VM placement) policy
1. Either add a new policy branch inside `BasicEdgeOrchestrator` (if it's a variant of
   FIRST/NEXT/BEST/WORST/RANDOM-fit), or write a new `EdgeOrchestrator` subclass (like
   `UAVEdgeOrchestrator`) if the placement logic is fundamentally different (e.g. needs
   location/range awareness, energy modeling, ML-based decisions à la `sample_app5`).
2. Override `getDeviceToOffload` (cloud/edge/mobile choice) and `getVmToOffload`
   (specific VM/host). If your scenario uses task partitioning, also override
   `getVmsToOffload(List<Task>, deviceId)` for batch-aware placement (default just calls
   `getVmToOffload` per task, blind to siblings).
3. Register the policy name string in `orchestrator_policies=...` and read it via
   `this.policy` inside your orchestrator (set by the `EdgeOrchestrator(policy,
   simScenario)` constructor).
4. Wire the class in `ScenarioFactory.getEdgeOrchestrator()`.

### 6.7 New network delay model
Extend `network.NetworkModel`, implement `initialize()`/`getUploadDelay`/
`getDownloadDelay` (+ the `*Started`/`*Finished` bookkeeping hooks used for queue state),
wire via `ScenarioFactory.getNetworkModel()`. `UAVNetworkModel` is the best starting
template if the scenario has UAV edge hosts.

### 6.8 New VM/host resource tier or allocation policy
Edge/cloud/mobile each follow the same trio: `XServerManager` (abstract, lifecycle) →
`DefaultXServerManager` (XML-driven concrete) → `XVmAllocationPolicy_Custom` (VM→host
binding policy). To change *how* VMs are packed onto hosts, edit/extend the relevant
`*VmAllocationPolicy_Custom`; to change *what* hosts/VMs exist, edit `edge_devices.xml`
(no code change needed) or `DefaultEdgeServerManager`/`DefaultCloudServerManager` if the
shape of the XML itself needs to change.

### 6.9 Soft task-timeout (feature/timeout)
Any task — plain or partitioned/DAG — still in flight (uploading, processing on a VM, or
downloading its result) `task_timeout` seconds after its own creation gets ONE
`SimLogger.TASK_STATUS.TIMED_OUT` outcome logged (counted in `failedTaskDuetoTimeout` and
printed in the "Mobility/WLAN Range/Network/**Timeout**" console summary line) — but the
task itself is **not** cancelled or stopped in any way: its upload/processing/download
keeps running to completion exactly as if the deadline had never been reached, consuming
network/VM resources normally throughout. This models a realistic timeout (a client gives
up waiting and reports an error, but the backend has no way to know that and keeps
computing/transmitting the already-in-flight work) rather than an instant kill switch.
This is a **core-engine, opt-in, PER-APPLICATION** feature — `task_timeout` is an optional
`applications.xml` tag (like `max_delay_requirement`), parsed into `SimSettings`'s
dedicated `taskTimeout[]` array (NOT the generic `taskLookUpTable` columns, since it has
its own `isTaskTimeoutEnabled(taskType)` helper, same convention as the partitioning
fields). Defaults to `0` (disabled) for any app that doesn't set it, so different apps in
the same `applications.xml` can have different urgency/deadlines, and no existing
tutorial's behavior changes unless its apps explicitly set `task_timeout > 0`.
- **Mechanism** (`DefaultMobileDeviceManager`): `armTimeout(topLevelTaskId, taskType)`
  schedules a `TASK_TIMEOUT` event `SimSettings.getTaskTimeout(taskType)` seconds after a
  task's creation (called once per plain task in `submitTask` with `task.getTaskType()`,
  or once per partitioned/DAG task in `submitPartitionableTask`/`submitDagTask` with
  `edgeTask.getTaskType()` — `topLevelTaskId` is a plain task's own cloudlet id, or a
  partitioned task's `parentTaskId`), recording the top-level id in `pendingTimeouts`
  (map to a VM-tier hint used only for logging, updated via `updateTimeoutVmTypeHint`
  as the task moves from uploading-to-cloud/edge to actually being bound to a VM —
  nothing is tracked per-child, since nothing needs to be undone). When `TASK_TIMEOUT`
  fires (`processTaskTimeout`): if the top-level id is no longer in `pendingTimeouts`
  (already resolved naturally before the deadline), it's a no-op; otherwise exactly ONE
  `TIMED_OUT` outcome is logged for the top-level task — via a `TIMED_OUT` branch in the
  existing `failPartition(...)` for a partitioned/DAG task (same "exactly one log entry
  for the parent" convention as every other partition failure reason — its children's
  `PartitionState.failed` flag, already set by `failPartition`, is reused as-is to
  silently no-op their own later pipeline-advancement/parent-finalization **without**
  skipping their network bookkeeping calls, which remain unconditional for exactly this
  reason), or directly via `SimLogger.timedOut(...)` for a plain task (whose own id is
  added to `timedOutTaskIds` so its later natural terminal event skips re-logging it,
  while every other call in that event — `uploadFinished`/`downloadFinished`/VM
  binding/`taskExecuted` — still runs exactly as normal). A DAG/partitioned task has only
  ONE `task_timeout` (read once from its `edgeTask.getTaskType()` at the top-level
  submission) applied to the WHOLE job, not per-child/per-layer.
- Adding a NEW terminal outcome (success or any failure reason) for a task type always
  requires remembering to resolve its timeout tracking too (`resolveTimeout(topLevelId)`
  for a plain task, or let `failPartition(...)` do it for a partitioned one) — otherwise
  a `pendingTimeouts` entry leaks for the rest of the run and could log a stale/incorrect
  TIMED_OUT outcome for a task id that has already resolved through a different path.

### 6.10 Per-UAV service-capability restriction & service placement policies (tutorial17 pattern)
Restricts a UAV to running only a declared subset of applications, instead of every UAV
being able to run every app (the pre-existing, still-default behavior). The subset is
either declared per host in `edge_devices.xml` (step 1) or computed by a service
placement policy (step 5, what tutorial17 uses).
1. **Config**: `applications.xml`'s optional `<service_index>` (integer) labels an app
   for this purpose - defaults to that app's own 0-based position in the file (the same
   value as `Task.getTaskType()`) when absent, so existing `applications.xml` files need
   no change. `edge_devices.xml`'s optional `<service_capability>` tag on any `<host>` is
   a comma list of these `service_index` values (e.g. `0,2`) - the host's UAV may ONLY
   run app(s) in that list. A host that doesn't set the tag remains UNRESTRICTED (runs
   every app), so every pre-tutorial17 `edge_devices.xml` is unaffected.
2. **Parsing** (`SimSettings`): `taskServiceIndex[]` (parsed in `parseApplicationsXML`,
   exposed via `getTaskServiceIndex(taskType)`) and `edgeHostServiceCapability` (a
   `List<int[]>` parsed in `parseEdgeDevicesXML`, exposed via
   `getHostServiceCapability(hostId)`) - the list's index `hostId` relies on
   `parseEdgeDevicesXML` traversing `<datacenter>` → `<host>` in the exact same document
   order, incrementing one global counter, as every `EdgeServerManager` implementation's
   own `hostIdCounter` when it later constructs the matching `UAV` object - so index i
   here always corresponds to the host actually assigned id i. A null/missing entry
   means unrestricted.
3. **Enforcement**: `UAV`'s original constructor reads its own capability list once via
   `SimSettings.getHostServiceCapability(id)` (every tutorial's `SampleEdgeServerManager`
   already passes its own `hostIdCounter` as the UAV's `id`); a second constructor takes
   the list explicitly (step 5). `UAV.canServeTaskType(serviceIndex)` returns `true`
   unconditionally when unrestricted, else checks membership. `UAVEdgeOrchestrator.getUAVToOffloadTo`
   skips any UAV for which `canServeTaskType(SimSettings.getTaskServiceIndex(task.
   getTaskType()))` is `false`, alongside its existing range/capacity checks - a task
   with NO capable, in-range, non-full UAV is rejected exactly like any other "no
   suitable VM" case (`REJECTED_DUE_TO_VM_CAPACITY`, no new failure reason needed).
4. **Not mobility-aware**: no `BasicUAVMobility`/`CentralizedUAVMobility` policy knows
   about a UAV's service-capability restriction - they still move every UAV based purely
   on device positions/priorities, oblivious to which app a nearby device is about to
   request. A capability-restricted UAV can therefore still end up far from the one
   device that needed it; see `tutorial17` for a scenario deliberately built to surface
   this (see §4).
5. **Service placement policy** (tutorial17): instead of hard-coding `service_capability`
   per host, `default_config.properties`'s `service_placement_policies` (comma list,
   parsed into `SimSettings.getServicePlacementPolicies()`, defaults to `ALL`) names the
   policies to compare. `edge_server/uav/ServicePlacementPolicy` turns a policy name into
   `int[][] place(numOfUAVs)` (per UAV id, the `service_index` values it hosts; supported:
   `SINGLE`, `ALL`, see §3). tutorial17's `SampleEdgeServerManager` is built with the
   policy, calls `place(SimSettings.getNumOfEdgeHosts())` in `startDatacenters()`, logs the
   resulting placement, and passes each UAV its own entry through the explicit-capability
   `UAV` constructor (so `edge_devices.xml` carries no `service_capability` tag there).
   `MainApp` validates every listed policy name up front and sweeps the policy as its
   innermost loop; the policy name is part of the `SIMRESULT_*` file name
   (`..._<MOBILITY>_<PLACEMENT>_<N>DEVICES_...`). To add a policy: add a name to
   `ServicePlacementPolicy.SUPPORTED_POLICIES` and a `case` in `place()`. Later
   per-service attributes (priority, size, popularity) should be parsed from
   `applications.xml` into `SimSettings` (next to `taskServiceIndex`) and read there by the
   new policy cases.
6. **UAV RAM: service cost and queue cost - the only thing that bounds a UAV's queue.** Two
   `applications.xml` tags (MB) make the RAM of a UAV's VM the real limit: `service_ram` is
   spent once on every UAV that hosts the app's service (a service is a `service_index`; apps
   sharing one must declare the same value), `queue_ram` is held by every task of the app for
   as long as it is queued **or running** on the UAV (a partition child holds
   `queue_ram / childCount`; weights of `dag_partition_weights` are ignored by this, as they
   are by the CPU share). **Every scenario that uses `UAVEdgeOrchestrator` (tutorial6-19) needs
   a `queue_ram` above 0 on every application** - `UAVEdgeOrchestrator.initialize()` throws
   otherwise, because a task with no RAM cost could never be rejected and its queue would grow
   without bound. `service_ram` may be 0, but every shipped file sets both. **The budget is
   always the RAM of the UAV's VM** (`<ram>` of its `<VM>` in `edge_devices.xml`, i.e.
   `UAV.getVm().getRam()`, 8000 MB in every tutorial), never the host's own `<ram>`:
   `free = vmRam - serviceRam - queuedRam`, so a UAV holds
   `floor((vmRam - hostedServiceRam) / queue_ram)` tasks of one kind (1 running, the rest
   queued). Parsed into
   `SimSettings` (`getTaskQueueRam`, `getServiceRam`, `getServicesRam(int[])`, and the RAM of
   each host's VM in `getVmRamOfEdgeHost(id)` - the host's first `<VM>`, the one `UAV.getVm()`
   returns, ordered like `edgeHostServiceCapability`). `UAV` computes its
   `serviceRam` once (an unrestricted UAV - tutorial6-16 - is charged for every service) and,
   since it is built before its VM exists, throws `IllegalArgumentException` if it exceeds the
   RAM the VM is declared with; `getQueuedRam()` sums
   `Task.getQueueRam()` over the VM scheduler's exec + waiting lists - nothing is booked or
   released, so a finished task (or one that ran past its soft timeout) frees its RAM by
   itself. Enforcement is two-fold: `UAVEdgeOrchestrator.getUAVToOffloadTo` skips a UAV that
   `!hasRamFor(task, reservedRam)` (reserving RAM per sibling batch, like the CPU load), and
   `DefaultMobileDeviceManager.submitTaskToVm(Task, double, Vm)` re-checks when a task reaches
   its UAV, because a partition child/stream node is placed *before* its upload and the free
   RAM may have changed meanwhile; it is then rejected like "no UAV found"
   (`REJECTED_DUE_TO_VM_CAPACITY`, or `failPartition`). A partition child keeps its parent's
   task type, so a UAV that hosts the parent's service is eligible for every one of its children
   (`UAV.canServeTaskType`), and an in-range one takes them as far as its RAM goes. A stream node is
   not a partition of the stream: it is an application request that holds its app's FULL `queue_ram`
   and needs its own app's service. One accounting difference: a plain task uploads to the NEAREST UAV
   before the orchestrator picks its UAV, so "no UAV in range" counts as a bandwidth failure for it, while
   a partition child is placed first and the same situation counts as VM capacity.
   `ServicePlacementPolicy` refuses a
   placement that does not fit (see §3); tutorial17-19's `MainApp` check it before the sweep.
   A RAM rejection has no failure reason of its own - it counts as a VM-capacity rejection.
   `vm_utilization_on_edge` no longer admits or rejects anything: it still ranks UAVs by load
   and feeds the utilization results, and its other uses are unchanged.
   **Values shipped with tutorial6-19** (MB, `service_ram` / `queue_ram`; an app has the same
   values wherever it appears, since its footprint does not depend on the scenario; the
   explanation is in each `applications.xml`): `TEXT_MESSAGE` 100/10, `PHOTO_MESSAGE` 250/350,
   `DISASTER_MAP_FUSION` 1500/2000, `SITUATION_AWARENESS_ALERTS` 600/550 (tutorial6-13: with
   every UAV hosting all of an app set's services a UAV holds 555 texts, 15 photos, 10 alerts
   or 2 map fusions in tutorial8-13); `MustPartitionTask` (tutorial14) and `DAG_WORKFLOW`
   (tutorial15) 1000/8400, deliberately MORE than the 7000 MB a VM has left, so an
   unpartitioned task never fits and N pieces hold 8400/N each (N=2 -> 1 per UAV, 4 -> 3,
   8 -> 6, 16 -> 13); `QUEUE_TASK` (tutorial16) 1000/2100 as a placeholder for the swept
   `queue_ram_policies`; the identical `SERVICE_APP_*` / `VIDEO_APP` .. `ALERT_APP` of
   tutorial17-19 1000/700 each, i.e. 10 tasks per UAV under `SINGLE` but only 5 under `ALL`.
   To change how deep a queue is, change `queue_ram` (or `service_ram`), not the CPU share.

### 6.11 Streams: DAGs whose nodes are applications/services (tutorial18 pattern)
A *stream* is a request type next to the plain applications: a DAG like `dag_layers` (§6.3b),
but each node is an **application** (a service) instead of a sub-task. A scenario can mix
plain applications (themselves possibly DAGs of sub-tasks) and streams freely; an application
may be requested by itself (devices assigned to it) and/or be a node of a stream.
1. **Config** (`streams.xml`, see §5): per stream `usage_percentage`, `poisson_interarrival`,
   `active_period`, `idle_period`, optional `task_timeout`, `dag_layers`, `dag_services`.
   `SimSettings.parseStreamsXML` validates them and exposes `getNumOfStreams()`,
   `getStream*(streamIndex)`, `getStreamNodeApplications(streamIndex)` (`int[layer][node]` =
   applications.xml index). Streams are **task types numbered right after the applications**:
   `getStreamTaskType(i) = numApplications + i`; `getNumOfTaskTypes()` (apps + streams) is the
   size for any per-type statistics, `getTaskName`/`isTaskTypeUsed` accept stream task types.
   `getTaskLookUpTable()` is still applications only, so nothing indexed by app type changes.
2. **Which request a device makes**: `IdleActiveStreamLoadGenerator` draws ONE type per device
   from the applications' and streams' `usage_percentage` together (must total 100) and then
   uses THAT type's own timing. An application that is only a stream node has
   `usage_percentage` 0 (its other tags are required by the parser but never used).
   **An application's `usage_percentage`/`poisson_interarrival`/`active_period`/`idle_period`/
   `task_timeout` never affect a stream it is a node of** - only its workload (length, data
   sizes, utilization, partitioning, ...) does.
3. **Execution** (`DefaultMobileDeviceManager.submitStream`): the stream request is logged as
   ONE task of the stream's task type. Layers are *released* one at a time
   (`releaseStreamLayer`), exactly like a DAG application's sub-task layers (§6.3b/§6.3c): every
   node's task(s) are built (a plain `Task`, or a partitioned node's first sibling batch via
   `preparePartitionedTask`) WITHOUT registering anything, the orchestrator chooses the UAVs of
   the whole layer in ONE `getVmsToOffload` call (`UAVEdgeOrchestrator`/`UAV.canServeTaskType`,
   §6.10), the relay delay is worked out, and only after it does `startStreamLayer` register and
   start the nodes on those UAVs (`submitPlainTaskToVm`, or `startPartitionedTask` with the
   preselected VMs - so a node that is itself a DAG/flat partition runs as exactly that). A
   node with no UAV (null) is rejected (`REJECTED_DUE_TO_VM_CAPACITY` - "dropped"), and **any
   failing node fails the whole stream** (no partial success, like a DAG's sub-task), with the
   node's own failure reason. Because UAVs are chosen when the layer is released, a plain
   stream node is placed BEFORE it uploads (a standalone plain request is placed after) and a
   device outside every capable UAV's range is "no UAV", not a bandwidth rejection.
4. **Inter-layer relay delay** (identical to §6.3c): a completed node reports its output (KB per
   UAV: a plain node's `getCloudletOutputSize()` on its UAV, a partitioned node's last layer's
   `currentLayerOutputKbByHost`) into `StreamState.layerOutputKbByHost` via
   `recordStreamNodeOutput`. When the layer is done, `getInterLayerRelayDelay` - the very method
   the sub-task DAG uses - takes, per destination UAV of the next layer, the output produced
   elsewhere divided by `uav_bandwidth`; the slowest destination decides, 0 when everything
   already sits on the destination UAVs (and for the first layer). A positive delay is logged on
   the stream (`SimLogger.addInterLayerDelay`) as UAV delay, folded into its network delay, and
   the layer starts after it (`SUBMIT_NEXT_STREAM_LAYER`, which carries the prepared nodes).
5. **Logging** (`SimLogger.addStreamNodeLog`): a node's `LogItem` is flagged with its stream id
   and, once it ends, is NOT added to the statistics - its network delays (WLAN up/down, UAV
   relay of a nested DAG) are added to the stream's entry, a failure becomes the stream's
   outcome, and the registered `StreamNodeListener` (the manager) is told. A node still running
   when the sim stops is not counted as uncompleted (its stream is). Per-stream statistics get
   their own `<STREAM_NAME>_GENERIC.log` (`numOfAppTypes` in `SimLogger` is now apps + streams).
   Every per-type statistics array has 3 extra aggregate slots after the task types
   (`numOfStatSlots`): all requests (console summary only - no file), the standalone
   applications only (`ALL_APPS_GENERIC.log` - identical to the old all-requests total in any
   scenario without streams) and the streams only (`ALL_STREAMS_GENERIC.log`, written only when
   streams exist); `getGenericFileLabel(slot)` decides which slots get a file.
6. **Timeout**: the stream's own `task_timeout` is armed (`pendingTimeouts`). A timeout never
   cuts a running node short, and unlike a plain task's soft timeout (§6.9) the stream is NOT
   logged at the timeout instant: if nodes of the running layer are still executing when it
   fires (`StreamState.timedOut`, `SimLogger.markStreamTimeoutPending` so a failing node can no
   longer become the stream's outcome), those nodes - including a node that is itself a whole
   sub-task DAG - run to their end, no further layer starts, and the stream is logged
   `TIMED_OUT` when the last of them has ended, whether it succeeded or failed. If no node is
   running at that moment (the stream is between layers, e.g. during a relay delay) it is logged
   `TIMED_OUT` immediately. Nodes never arm the application's `task_timeout`.
7. **Not modelled (extension points)**: a stream node is requested from the device's location
   at the moment its layer is released (not after the relay delay, as for a DAG's sub-tasks).
8. **New scenario**: copy `applications/tutorial18` (`MainApp` takes `streams.xml` as an extra
   argument and calls the 4-argument `initialize`; the factory returns
   `IdleActiveStreamLoadGenerator`) and `scripts/tutorial18`.

### 6.12 Service-aware UAV mobility & world events (tutorial19 pattern)
Goal: UAVs move to where the services THEY host are requested, and the requests are made to
move, so the difference shows. Two independent pieces:

1. **Service-aware policies** (`CentralizedUAVMobility` cases `SERVICE_KMEANS`, `SERVICE_APF`,
   `SERVICE_CAPACITY_FILL`, algorithms in `ServiceAwareUavPolicies`). All three work on the
   **demand** of `ServiceDemandTracker.snapshot(...)`: one entry per request made during the last
   `service_demand_window` seconds (plus the next `service_demand_lookahead` seconds, an oracle -
   0 by default, so policies only react to what already happened), located where its device is
   NOW, weighted by `MobilityModel.getPriority`, and tagged with the service it needs (a stream
   request gives one entry per node service). A demand entry only counts for UAVs that host its
   service (`UAV.canServeTaskType`) - that is the one difference to the service-blind
   counterparts; with every UAV hosting every service they behave alike (use `SINGLE`
   placement to compare them). A UAV nothing pulls holds its position; with no demand at all
   nobody moves.
   - `SERVICE_KMEANS`: Lloyd's algorithm of `PRIORITY_KMEANS`, but a demand entry joins the
     nearest center of a UAV hosting its service. Converges fast; the UAVs of a service all go to
     that service's densest demand, so it ignores capacity and a hot spot gets about ONE UAV per
     service (great at low load, overloaded at high load).
   - `SERVICE_APF`: attraction only from demand the UAV can serve, repulsion between UAVs scaled by
     the overlap (Jaccard) of what they host, so UAVs hosting different services stack where a
     stream needs several at once. Like `APF` it reacts slowly to far demand (force ~ 1/d^2) and
     overlapping events pull a UAV in between.
   - `SERVICE_CAPACITY_FILL`: `CAPACITY_FILL`'s grid and per-UAV capacity, per (cell, service):
     the highest-demand pairs get the nearest unassigned UAV hosting the service, more UAVs while
     the demand is uncovered. Spreads several UAVs of a service over a crowd - the most robust.
2. **World events** (`events/WorldEvent`, listed in the scenario's `events.xml` and read by `WorldEventLoader`;
   `EventMobilityModel`, `EventLoadGenerator`). With `event_gather=true`, every event is considered ONCE per user,
   at the first mobility step of its window at which the user is free (not on its way to / at
   another event): a user within the event's `attractionRadius` then goes with probability
   `participation` - it walks to a point within 70% of the radius at `event_gather_speed`, stays
   within 90% of it while the event lasts and walks home when it ends.
   With `event_requests_only=true`, `EventLoadGenerator` skips the normal idle/active generation
   (and the 100% `usage_percentage` check) and instead draws, per event and device, Poisson
   arrivals (mean `requestInterarrival`) from `start` to `end`, keeping a request only if the
   device's position at that time is inside the event's `radius`; the request is the event's
   application/stream (a stream is built by `IdleActiveStreamLoadGenerator.createStreamRequest`),
   and no other request is ever made. Because the whole task list is generated before the run,
   `SimManager` now initializes the mobility model BEFORE the load generator (so a generator can
   look up where a device is - see §7).
3. **Logging / plotting**: `SimLogger.addEventLog` -> `<prefix>_EVENTS.log`; tutorial19's
   `plotUserLocationHeatmapVideo.py` draws the active events and colors UAVs by hosted service, and
   right below the map a **timeline** of the events: a time axis with a vertical line at the start of
   every event topped by the colored symbol of the event's TYPE (what it requests: events asking for the
   same thing share one symbol, each distinct request gets its own color + marker; the legend names the
   types), and a dot that moves along the axis as the video plays - so
   the observer sees an event coming. Event labels on the map are kept inside it.
   The statistics are the tutorial18 ones: applications and streams each get their own plot folder.
   **Several events files**: every `events*.xml` of `scripts/tutorial19/config` is a separate run of the
   whole tutorial (MainApp loops over them when started without arguments; `simulation.list`'s 5th
   field may be a pattern such as `events*.xml`, which `run_scenarios.sh` expands). Results are kept
   apart by the event name (`config/event_names.properties`): `sim_results/tutorial19/<name>/ite<N>/`
   from `MainApp` (or `output/<date>/<scenario>/<name>/ite<N>.tar.gz` from `run_scenarios.sh`),
   and `plot.sh` runs every plot script once per events file with `PLOT_EVENT=<name>` (read by
   `config.py`), writing to `<PLOT_RUN_DIR or sim_results/tutorial19>/<tutorial name>/<name>/` next
   to a copy of that events file. Shipped: `events.xml` = `MixedEvents` (the 7 events above), and two
   test beds for UAV mobility policies:
   - `events_multisite.xml` = `MultiSite`: ONE request (`VIDEO_APP`, service 0 - hosted by only 4 UAVs)
     from FOUR places: `STADIUM_MAIN` in the middle (radius 150 m, 300-1500 s, ~2 UAVs' worth of
     requests at 800 users) and, while it still runs, three small `FANZONE_*` events on the edges
     (radius 70 m, started a minute apart from 900 s, over before 1500 s; ~0.5-0.7 of a UAV each).
     Tests where the 4 VIDEO UAVs go when demand for one service is split over a big and three small
     sites (the sites are ~700 m apart, so each move takes 30-50 s).
   - `events_silentcrowd.xml` = `SilentCrowd`: the biggest crowd is not where the demand is.
     `TOWN_SQUARE` (middle, ~450 people at 800 users) requests `VIDEO_APP` once per ~13 min each (a
     decoy for policies that follow users), `CHEMICAL_LEAK` (south-east corner, 300-900 s) asks
     for `RESCUE_STREAM` (all 4 services at once, so UAVs of different services must stack on one spot)
     and `POWER_OUTAGE` (north-west corner, 1000-1600 s) asks for `TRAFFIC_STREAM` (MAP + ALERT only):
     the demand jumps 1050 m across the map after a 100 s pause (~70 s of flight, longer than
     `service_demand_window`), so it also shows reaction delay.
   Measured on one run at 800 users (failed requests): `MultiSite` apps - `SERVICE_KMEANS` ~26%,
   `SERVICE_APF` ~45%, `SERVICE_CAPACITY_FILL` ~51%, `PRIORITY_KMEANS` ~100%; `SilentCrowd` streams -
   `SERVICE_KMEANS` ~2%, `SERVICE_CAPACITY_FILL` ~11%, `SERVICE_APF` ~65%, `PRIORITY_KMEANS` 100%.
4. **Typical result** (tutorial19 defaults, 10 iterations, failed requests): the baseline
   `PRIORITY_KMEANS` fails ~60-90% of the applications and ~95-99% of the streams; the
   service-aware policies are far better - `SERVICE_KMEANS` best at 100 users (~5%) but ~70% /
   ~50% at 800, `SERVICE_CAPACITY_FILL` ~12-28% / ~30%, `SERVICE_APF` ~10-35% for applications but
   ~60% for streams (slow to bring ALL the services of a stream to the same place).
5. **New scenario**: copy `applications/tutorial19` and `scripts/tutorial19`, edit
   `events.xml` (add, remove or edit `<event>` entries: positions, windows, request names - any
   mistake fails with a message naming the event) and `applications.xml`/`streams.xml`. To compare several
   sets of events, add another `events_<anything>.xml` next to it and give it a name in
   `config/event_names.properties`. Make sure the events lie inside the
   `*_bound` area, that every requested application/stream has `usage_percentage` > 0 (else it
   gets no `_GENERIC.log` and no plot), and that `service_placement_policies` is `SINGLE` (or
   another placement where UAVs host different services).
6. **Not modelled (extension points)**: events are exactly the ones listed in `events.xml` (a random
   generator - e.g. exponential interarrival times - would only need to return a `List<WorldEvent>`
   in place of `WorldEventLoader.load`); events are circles with a uniform
   participation probability; a user is drawn to at most one event at a time, and an event is only ever considered once per user (it
   is not reconsidered if the user was outside its attraction radius then);
   only the centralized controller is service-aware (no decentralized variant).

### 6.13 Searcher UAVs & grid mobility (tutorial20 pattern)
Goal: the first piece of the combined experiments - a swarm with SEARCHER UAVs that fly a fixed
pattern, one per map cell, that covers their cells while letting neighbouring searchers meet and talk to
each other once a lap (what one finds - events, added later - can be passed on). Workers are the UAVs of every earlier tutorial.

1. **Roles, speeds, radii and altitude per UAV** (`edge_devices.xml`, all optional, per `<host>`): `<role>`
   (`SEARCHER` or `WORKER`, the default) and the whole numbers above 0 `<speed>` (m/s, default
   `UAV.DEFAULT_SPEED` = 15), `<service_radius>` (m, how far the UAV reaches a user, default `UAV.SERVICE_RADIUS` = 100),
   `<communication_radius>` (m, how far it reaches another UAV, default its service radius), `<sensing_radius>` (m,
   how far it detects events, default 0 = nothing) and `<altitude>` (m, informational: every radius is a distance
   on the map, so the altitude is in no distance - see §7). `SimSettings.parseEdgeDevicesXML` records them per host id
   (`getHostRole/getHostSpeed/getHostServiceRadius/getHostCommunicationRadius/getHostSensingRadius/getHostAltitude`,
   0 = not set) and `UAV`'s constructor reads them by its own host id like the service capability, so no
   `SampleEdgeServerManager` has to change. A file without them behaves exactly as before. A searcher serves no
   user and hosts no service (`UAV.canServeTaskType()` false, service RAM 0, skipped by `ServicePlacementPolicy`,
   `UAVEdgeOrchestrator` and `UAVNetworkModel.findNearestUAV`); its weaker CPU/RAM only is the
   `<core>/<mips>/<ram>` of its host and VM. A link between two UAVs (`UAVNetworkModel.getUavRelayDelay`, and what a UAV
   can hear - `UAV.isInCommunicationRange`) is as long as the SHORTER of their two communication radii (both radios have to
   reach): every pair 300 m in tutorial20 (searcher - searcher, searcher - compute UAV and compute UAV - compute UAV). tutorial20's
   `edge_devices.xml`: workers (the "computer" UAVs) = the
   Jetson Orin NX 16GB of tutorial19's file (8 cores, 5000 MIPS, 16384 MB; VM 1 core, 2500 MIPS, 8000 MB) flying at
   50 m with a 120 m service radius and a 300 m communication radius; searchers = a weaker Jetson Orin Nano 8GB (6 cores, 3750 MIPS, 8192 MB;
   VM 1 core, 1875 MIPS, 4000 MB) flying at 100 m at 30 m/s with a 70 m sensing radius and a 300 m communication
   radius (no service radius: they serve no user).
2. **The grid** (`SearcherGrid`, policy `SEARCHER_GRID`): `searcher_grid_cells` (default 4) equal
   cells, one searcher per cell - the cell is the one the searcher's DATACENTER lies in (cells are
   numbered row by row from the top-left, `y` pointing north: 0 top-left, 1 top-right, 2 bottom-left,
   3 bottom-right). Every searcher flies a circle, mirror images of one master circle: top-left starts
   at its east-most point and flies clockwise, top-right is its mirror image about the vertical middle
   line (starts at the west-most point, counter-clockwise), the bottom two mirror the top two about the
   horizontal middle line, so every searcher works the same way as its neighbours. They are therefore always at
   the same angle of their circles and exactly horizontally/vertically aligned with their neighbours, whose
   distance is `2 * (margin + r * (1 - cos(angle)))`: it swings from `2 * margin` - where the two pass each other
   next to the border they share (the top and bottom pairs at the start of a lap, the left and right pairs a quarter
   of a lap later) - to `2 * (margin + 2r)` half a lap after. **Neighbours do NOT stay in reach of each other**: they
   talk while they are close (within the communication radius `R`, i.e. while `cos(angle) >= 1 - (R / 2 - margin) / r`,
   `SearcherGrid.getContactFraction()` of a lap) around that meeting, then move apart to cover their own cells, and
   meet again a lap later. So the circle's size comes from the cell alone, independent of the other searchers and of `R`:
   `searcher_circle_radius` (default 0) is the biggest circle that fits the cell - concentric with it, `margin`
   (`searcher_border_margin`; tutorial20: 120 m) from all four borders, `r = cell size / 2 - margin` - or any smaller
   value, then tangent to the two borders the cell shares with its neighbours (centred `margin + r` from both).
   With `margin = 120` and a 500 m cell: `r = 130 m`, neighbours 240-760 m apart, a lap of 27.2 s at 30 m/s, in reach
   of each other (`R = 300`) for 22% of it (6.0 s at a time). The margin trades the circle's size and the contact time
   against distance from the borders: with `margin = 10` (circles of 240 m, neighbours 20-980 m apart, lap 50.3 s) they would
   be in reach for 36% of a lap (18.3 s). The margin must be above 0 (neighbours would be at the same point) and at most
   `R / 2` (they would never be in reach). All the circles have the same radius and speed - that is
   what keeps the mirror symmetry (and a meeting every lap) - so the searchers must all declare the same `<speed>`.
   (An earlier version sized the circle so that neighbours NEVER lost each other, `r = (R - 2) / 4 - margin / 2` =
   69.5 m for a margin of 10 m.)
3. **Movement**: every `uav_mobility_interval` seconds (tutorial20: 1 s) `SwarmUAVMobility` moves all
   the searchers to `SearcherGrid.getPosition(hostId, now)`; in between they hold, so the interval must be
   short next to the lap or the circle becomes a polygon (the lap time is printed at the start of every
   scenario). The compute UAVs start where they always did (random offset within 100 m of their datacenter) and
   move one step each, see point 6.
4. **Validation** (up front, `MainApp` calls `SearcherGrid.fromSettings()`): exactly one searcher in each cell, all
   searchers with the same speed and communication radius, a margin above 0 (else neighbours would be at the same
   point when they pass each other), a circle that fits its cell (`searcher_circle_radius` at most `cell size / 2 -
   margin`). 9 cells (3x3, for a 32-UAV swarm) is rejected with a message - the searchers of its middle row/column
   have several neighbours to meet, so the mirror construction does not carry over unchanged.
5. **Logging/plot**: `uav_location_check_interval` (minutes; default = `location_check_interval`) is the
   interval of the UAV position log (`_UAV_LOCATIONS.log`) alone, so the circles can be logged every second
   without logging every user that often. Three plots in `scripts/tutorial20/python/` (all in `plot.sh`, all read
   the logs of one run - `--iteration`, `--num-devices`, `--scenario` select it) check that the mobility does what it should:
   - `plotSearcherTrajectories.py`: the searchers' paths on the map (cells, workers, communication and sensing radius)
     and the distance between neighbouring searchers over time against the communication radius - the dips below it are
     the meetings (`--duration`, default 120 s = 2.4 laps).
   - `plotSearcherCoverageHeatmap.py`: how well the searchers SENSE the map, from the logged positions: a heat map of the
     share of the run every point was within the sensing radius of at least one searcher, and one of the longest
     stretch each point went without one (the worst-case wait for a searcher to come by; gray = never sensed, color
     scale capped at the 95th percentile), with a summary printed. With the shipped setup (margin 120 m: circles of 130 m,
     sensing radius 70 m) the searchers sense ~6% of the map at any one moment (four separate 70 m discs) and ~46% at some
     moment: a ring of 140 m around every circle. 54% is never sensed - the middle of every cell (a hole of radius
     `r - sensing radius` = 60 m), the strips along the borders and the corners of the map - and a point that is sensed
     waits 25 s (median) to 28 s (95%) between two visits (a lap is 27 s). Sensed share by border margin (the biggest
     circle each, sensing radius 70 m): 10 m 60%, 40 m 66%, 80 m 60%, 120 m 46%, 140 m 39% - a circle close to the borders
     leaves a big hole in the middle of its cell, one far from them leaves the borders; `searcher_border_margin` and
     `searcher_circle_radius` set it.
   - `plotUserLocationHeatmapVideo.py`: a video (~100 s to render for the 1800 s run, 1 frame per simulated second,
     10 fps) of the users' heat map with the searchers (star in the color of their cell, shaded sensing disc, dotted
     communication circle, path of the last 20 s), the workers and a line between neighbouring searchers - thick and
     green while in range (around the meeting), thin, faint and red-dashed when not - and the number of links in range in
     the title. `--frame-step`, `--fps`, `--start`,
     `--duration` and `--trail` select the frames; it needs the ffmpeg binary. The users' log is sparser than the
     UAVs' (every 6 s), so a frame shows their latest logged positions.
6. **Compute UAVs** (`compute_uav_mobility_policy`, `local_force_repulsion_gain`, `SwarmUAVMobility`, `LocalForcePolicy`): `NO`
   holds them still, `LOCAL_FORCE` (tutorial20) is `BasicUAVMobility`'s rule - drawn to the centroid of the active users
   within the UAV's own service radius (120 m), pushed away by every compute UAV it knows with `gain / distance^2` metres,
   at most `speed * uav_mobility_interval` (15 m) per step, a random axis step when nothing draws or pushes it - with three
   differences:
   - *Who it knows.* There is no cloud or controller, so a compute UAV only uses what it can learn from the compute UAVs
     it can talk to: those within the link radius (300 m between compute UAVs, `UAV.getLinkRadius`). Measured with the
     shipped setup (5 iterations, 100-800 users, failed share averaged over them): 150 m 44.2%, **300 m 40.2%**,
     500 m 41.3%, 1000 m 42.0% - a small effect, a little worse only when a UAV hears too few neighbours (150 m: nearest
     neighbour 169 m apart instead of ~200 m). 300 m is also what commodity Wi-Fi reaches; the model gives a 300 m link
     `30%` of `uav_bandwidth` (a 500 m one 18%, see `UAVNetworkModel.getBandwidthAtDistance`), plenty for position beacons,
     and it lets a UAV hear most of its quadrant, never the whole 1000 m map.
   - *Who it ignores.* Searchers are never known, whatever their distance, and a searcher never reads a compute UAV's
     position: compute UAVs fly right through the searchers (1 m apart at the closest in the shipped run) and the
     searchers' circles are exactly what they were with static compute UAVs. `getKnownComputeUavs` is that rule in one place.
   - *How hard it pushes* (`local_force_repulsion_gain`, metres at a distance of 1 m). Two UAVs that see the same users are
     drawn to the same centroid by a spring (its length is the distance, whatever it is) and pushed apart by a repulsion
     that falls with the square of the distance, so they come to rest `(2 * gain)^(1/3)` apart: **34 m for
     `BasicUAVMobility`'s 20000**, 79 m for 250000, 120 m (a service radius) for ~864000. Far UAVs are NOT the cause of
     the pairs that were seen close together in the video (logged: the push from all the others together is ~1 m at 20000
     and 300 m of knowledge; the pull to the shared users ~10 m and the mutual push ~9 m, which balance at ~50 m) - the
     weak mutual push is. Measured at 3 iterations each (UAV pairs within 60 m of each other for more than half the run,
     of 66 pairs; failed share): 20000 - 3.7 pairs at 100 users (0.3 at 800), 53% / 52% failed; 100000 - none, 40% / 46%;
     **250000 - none, 37% / 42%**; 500000 - none, 31% / 43% but 1.5% of the UAV-time within 20 m of a map edge at 100
     users (the repulsion alone starts to spread them); 864000 and 2000000 - none, but 3-5% at the edges at 100 users. Over the whole
     sweep (5 iterations) 250000 and 500000 fail the same share (34-43%), and static compute UAVs (`NO`) 69-73%. Two UAVs
     that rest 34 m apart have 82% of their 120 m service discs in common (59% at 79 m), so the extra UAV adds little
     coverage; tutorial20 uses 250000.
   All the compute UAVs decide from the same positions (the start of the tick), then move together, so none acts on a
   neighbour that has already moved. At 100 users they move 1.8 m/s on average (95% under 7.6 m/s, top speed 15).
   **Missions (for the searchers' alerts).** Later in the scenario a searcher that senses an event will inform the
   compute UAVs it can reach (300 m), and the ones that host the service the event
   needs will be sent there: `SwarmUAVMobility.assignMission(uav, location)` is that hook (see its row in §3). While on a
   mission a compute UAV flies at top speed straight to the target and stays, ignoring the users and the other UAVs,
   which still repel from it; `clearMission` hands it back to its compute policy from where it is. Nothing calls it yet.
7. **Not modelled (extension points)**: searchers do not detect anything or inform anyone yet (nothing
   sends a message between UAVs - `UAVNetworkModel.getUavRelayDelay` is already there for it, and the contact windows
   of §6.13 point 2 say when it can happen); the 3x3 grid; searchers with different speeds or communication radii (the
   mirror symmetry needs one shared circle and speed); service-aware compute UAV mobility (`LOCAL_FORCE` is blind to which
   service a UAV hosts - the missions above are where that choice will be made); a delay in what a compute UAV knows about its
   neighbours (it uses their positions as of the same tick).
8. **tutorial20's setup**: tutorial6's users (random walk, `SampleMobilityModel`), tutorial8's basic requests
   (`applications.xml`: `TEXT_MESSAGE` 70% and `PHOTO_MESSAGE` 30%, their values copied unchanged; the SAR apps and
   the four `SERVICE_APP_*` of tutorial17 are not used) and `IdleActiveLoadGenerator`, hosted by every compute UAV
   (`service_placement_policies=ALL`; the heavier services - e.g. language-model layers - will be placed by the
   service placement policy later; the searchers host none). No task partitioning, SAR users or events. 36-43% of the
   tasks fail (100-800 users, 10 iterations), against ~70% with static compute UAVs: 12 compute UAVs of 120 m
   service radius cannot cover the map - the baseline the next sections are to improve on. A run's result files are
   named `..._SEARCHER_GRID_ALL_...`, with a `TEXT_MESSAGE_GENERIC.log` and a `PHOTO_MESSAGE_GENERIC.log`.

## 7. Known gotchas / pre-existing quirks (verified in code)

- **`SimManager` initializes the mobility model BEFORE the load generator** (it used to be
  the other way round; since tutorial19). A load generator may therefore ask
  `getMobilityModel()` where a device is while it builds the task list (tutorial19's
  `EventLoadGenerator` does); the mobility model must not need the task list in
  `initialize()`. No existing mobility model did. (Results of older tutorials only differ by
  the random-number draw order - statistically identical, checked on tutorials 14/15/17/18.)
- **The service-aware UAV policies only differ from the blind ones when UAVs host DIFFERENT
  services** (`SINGLE` placement). Under `ALL` they are, by design, the same policies counting
  requests instead of devices. Their effect also depends on where requests come from: with
  uniformly spread users (no events) service-aware UAVs have nothing to react to.
- **`EVENTS.log` is only written when events were added with `SimLogger.addEventLog`**
  (tutorial19+); scenarios without events produce no such file.
- **A stream layer starts its nodes in order, and stops at the first one no UAV can take.**
  `releaseStreamLayer` already knows at release time which nodes of the layer found no UAV, but
  `startStreamLayer` still starts the nodes ahead of the failing one (uploading and running them
  for nothing, since the stream is then failed) and not the ones behind it - exactly what a
  DAG application's sub-task layer does (`submitChildTaskBatch`), which streams mirror on
  purpose. Failing the stream at release instead was measured on tutorials 18/19 (400 users, 10
  iterations): failure rates move by at most ~1-2 points (the baseline's streams by ~5), the
  ranking of the policies does not change - so it has not been changed.
- **Timeouts have no column in `GENERIC.log`.** A TIMED_OUT stream/application counts in
  `failed` (column 2) but in none of the failure-reason columns (bandwidth, VM capacity,
  mobility, WLAN range); `failed - (those four)` is the number of timeouts. The
  failure-reason plots (`percentage_of_failed`) therefore only add up to 100% when nothing times
  out - true for tutorial 19, whose admission check keeps queues short at every swept load.
- **Stream node placement is only as good as the service availability around the device.**
  With `SINGLE` placement a stream needing several different services at once almost never
  finds all of them within `UAV.SERVICE_RADIUS` of the device - expect near-0% completion for
  wide streams (tutorial18's `SURVEILLANCE_STREAM` needs all 4 services); that is the model
  working, not a bug. Stream statistics are per *request*, so a stream failing early is one
  failed request however many nodes it had.
- **`usage_percentage` of applications + streams must total 100** when a scenario uses
  `IdleActiveStreamLoadGenerator` (it exits otherwise, naming the sum) - a stream-only
  application therefore needs `usage_percentage` 0, not a share of the 100.
- **`partition_strategy` is still parsed-but-unused for FLAT partitioned tasks.**
  `DefaultMobileDeviceManager.splitTaskProperty` always splits length/upload/download
  equally among children, regardless of the `partition_strategy` XML value - `EQUAL` is
  the only value any flat (non-DAG) app's `applications.xml` sets, and it's not even
  checked there. A *DAG* task's split (`splitTaskPropertyIntoDagLayers`) DOES read
  `partition_strategy` (plus a per-run override, see §6.3b) - don't assume this gotcha
  still applies to `dag_layers` apps.
- **`task_partition_policies` is a NO/not-NO toggle, not a real policy enum.** Any policy
  name other than `"NO"` currently behaves identically (whatever `applications.xml`'s
  per-app `partitionable` says). See §6.3.
- **A DAG task's two split strategies only change per-sub-task SIZE, never the layer
  structure/dependencies themselves** - `"EQUAL"` and `DAG_PARTITION_STRATEGY_LAYER_EQUAL`
  (tutorial15's `FULL_LAYERED`) both still submit the exact same `dag_layers` dependency
  waves; only how much length/upload/download each sub-task carries differs. See §6.3b.
- **`UAV.SERVICE_RADIUS` is `public static` and only the DEFAULT service radius** (100). Since
  tutorial20 every UAV has its own radii (`getServiceRadius()`, `getCommunicationRadius()`, from
  `edge_devices.xml`), and `UAVEdgeOrchestrator`/`UAVNetworkModel` use those. The decentralized
  policies (`BasicUAVMobility`, `VoronoiPartitioner`) still read the static default, which is only
  right while every UAV has the default radius (every tutorial before tutorial20).
- **The radii and the altitude of a UAV are distances on the map.** A UAV's `<altitude>` is informational:
  no distance of the simulation is three-dimensional, so a radius is a ground distance. (If the radii
  were slant ranges, the ground reach would be `sqrt(radius^2 - altitude difference^2)` - e.g. ~109 m instead
  of 120 m for a worker (50 m) and a user on the ground.)
- **`LOCAL_FORCE`'s default repulsion gain (20000) lets two UAVs that see the same users rest ~34 m apart** (the
  attraction is a spring, the repulsion falls with the square of the distance: `d = (2 * gain)^(1/3)`), so their service
  discs almost coincide and the pair behaves like one UAV - the tutorial20 swarm visibly paired up and failed ~53% of the
  tasks instead of ~37%. Far-away UAVs are not the cause (their push is ~1 m). `local_force_repulsion_gain`
  changes it per scenario (tutorial20: 250000, 79 m); `BasicUAVMobility` still uses the 20000 constant. See §6.13 point 6.
- **MATLAB plotting scripts under `scripts/tutorialN/matlab` are not wired to the
  UAV-mobility axis** (they key off `getConfiguration(5)/(6)` = orchestrator policies
  only) and tutorial6's matlab `getConfiguration.m` had a stale `tutorial1`-copy-paste
  filename bug (fixed during the tutorial8 work — verify similar staleness before trusting
  other tutorials' matlab scripts blindly).
- **UAV location logging is core, not UAV-specific**: `SimManager` always schedules
  `GET_UAV_LOCATION_LOG` and calls `SimLogger.addUavLocationLog`, but it's a harmless
  no-op unless edge hosts are actually `UAV` instances (checked via `instanceof`) —
  tutorial1-5 (plain `EdgeHost`) simply never populate `_UAV_LOCATIONS.log`.
- **`DefaultUAVMobility` sets `edgeServerManager = null`** in `initialize()` — fine since
  it never uses it (no-op `processMoveEvent`), but don't copy this pattern into a real
  policy.
- **How a VM's queue is bounded (verified in `CloudletSchedulerSpaceShared` +
  `UAVEdgeOrchestrator`).** A task queues only when every PE of its VM is busy
  (`currentCpus - usedPes < numberOfPes`) - `vm_utilization_on_edge` plays no part in
  that and never changes execution speed. How many tasks the orchestrator lets into a VM at
  all depends on the orchestrator: `BasicEdgeOrchestrator` and the sample orchestrators
  (tutorial1-5) check `predictUtilization <= 100 - getTotalUtilizationOfCpu(now)`, and
  `getTotalUtilizationOfCpu` sums the EXEC list only, so they never see the waiting list and
  place no bound on queue depth. **`UAVEdgeOrchestrator` (tutorial6-19) admits by RAM alone**
  (§6.10 step 6): a UAV's VM holds `floor((vmRam - hostedServiceRam) / queue_ram)` tasks of one
  kind (1 running + the rest queued), counting the running task, the waiting list and the RAM
  already reserved in the same batch; anything else is `REJECTED_DUE_TO_VM_CAPACITY`. (Before
  that it was the CPU share, `floor(100 / vm_utilization_on_edge)` - the same bound, with
  `queue_ram` playing the role of `u`, which is why tutorial14/15/16 kept their queue
  depths.) With Poisson arrivals and exponential
  lengths that is an M/M/1/K queue with K = that bound - tutorial16 reproduces the
  textbook blocking `rho^K(1-rho)/(1-rho^(K+1))` and mean wait to within a few percent.
  There is no queue-delay metric: the wait is folded into the processing time
  (`serviceTime - networkDelay`). `Cloudlet.getWaitingTime()` exists but nothing logs it.
- **CloudSim drops the finish event of very short tasks (fixed everywhere via
  `core/CloudletSchedulerSpaceShared_Custom`).**
  `Datacenter.processCloudletSubmit` runs `updateCloudletProcessing()` and then schedules
  the finish event of a cloudlet that starts running right away at its raw estimated
  finish time, but `updateCloudletProcessing()` silently skips any update requested less
  than `CloudSim.getMinTimeBetweenEvents()` (0.01 s in every MainApp) after the previous
  one. A task whose service time is below that window (~1% of tasks with exponential
  lengths at 1 s mean service) was never completed and kept occupying the exec list until
  some later submit triggered another update. On a VM that admits one task at a time
  (e.g. a `queue_ram` above half of what is left of a 1-core UAV's VM RAM; before RAM
  admission, `vm_utilization_on_edge` > 50) nothing else is ever admitted, so the VM
  deadlocked for the rest of the run (~98% rejected instead of ~50%); on busier VMs it
  only delayed that task's completion by an arbitrary amount. Every VM creation site
  (`DefaultEdgeServerManager`, `DefaultCloudServerManager`, every tutorial's
  `Sample*ServerManager`, sample_app3/5's own managers) now passes
  `CloudletSchedulerSpaceShared_Custom`, which floors the submit-time finish estimate at
  `minTimeBetweenEvents + 0.001`, so only tasks with a service time below ~11 ms are
  touched, and only by completing a few ms later. **Any new manager that creates a VM
  must use it instead of `CloudletSchedulerSpaceShared`.**
- **Server utilization averages skip the warm-up period.** `SimLogger.simStopped()` only
  averages `VmLoadLogItem` samples taken at or after `warm_up_period` into the GENERIC
  logs' VM-load columns and the console summary, matching the task statistics (a
  warm-up-inclusive average used to understate it, e.g. 39.5 vs 43.8 in a tutorial16
  run). `*_VM_LOAD.log` still contains the whole time series, warm-up included. Results
  generated before this change include the warm-up samples.
- **UAV WLAN delay uses real data (changed).** `UAVNetworkModel` no longer derives the
  delay from M/M/1 on mean task sizes/inter-arrival times and a count of nearby devices.
  Payload, device↔UAV distance and link backlog all come from what really happened (see
  the class table), so network delay now follows each task's own size, and a device that
  walked out of the UAV's radius while its task was queued fails the *download* (failure
  reason 3 / `UNFINISHED_DUE_TO_BANDWIDTH`) - the old model measured that distance from the
  stale submit-time position. Results generated before this change are not comparable.
- **Warm-up now also covers tasks rejected before upload.** `SimLogger.LogItem` used to
  set a task's warm-up flag only in `taskStarted()`, which is never reached when the task
  is rejected earlier (e.g. out of every UAV's service radius ->
  `REJECTED_DUE_TO_BANDWIDTH`), so those tasks counted as failures (start time 0.0) in the
  reported "percentage of failed tasks" even during warm-up. The flag is now initialised
  from the clock when the log entry is created (`taskStarted()` still overrides it), so
  results generated before this fix over-count early failures in UAV tutorials.
- **A plain task that times out no longer crashes the run when its cloudlet later
  returns (fixed; tutorial8-12 apps with `task_timeout` used to die on the first one).**
  `DefaultMobileDeviceManager.processTaskTimeout` logs `TIMED_OUT` through
  `SimLogger.timedOut`, whose `recordLog` removes the task's `LogItem`, while the cloudlet
  keeps running (§6.9). Its later `processCloudletReturn`/`submitTaskToVm` calls
  (`SimLogger.taskExecuted/setDownloadDelay/taskAssigned`) used to hit `taskMap.get(id) ==
  null` -> `NullPointerException`; those three `SimLogger` methods now ignore a task that
  has already been recorded. Any NEW per-task `SimLogger` mutator that can be reached after
  a timeout must be null-tolerant the same way.
- **Tutorial1-5 and the sample apps no longer initialize** (pre-existing):
  `SimSettings.initialize` reads `uav_mobility_options` unconditionally
  (`prop.getProperty(...).split(",")`) but their `default_config*.properties` don't define
  it -> `NullPointerException` at `SimSettings.java:315`. Adding any
  `uav_mobility_options=...` line is enough (those scenarios don't use it).
- See [/memories/repo/tutorial8_sar_scenario.md](/memories/repo/tutorial8_sar_scenario.md)
  for tutorial8-specific build/run commands and additional history (e.g. the
  `LOCAL_FORCE` UAV policy's tuning constants, tutorial6 `compile.sh`/matlab bugs found
  and fixed).

## 8. Build & run

Each tutorial is self-contained under `scripts/tutorialN/`:
```bash
cd scripts/tutorialN && sh compile.sh   # javac, outputs to bin/
```
Run manually from repo root (adjust package/tutorial folder name):
```bash
java -classpath 'bin:lib/cloudsim-7.0.0-alpha.jar:lib/commons-math3-3.6.1.jar:lib/colt.jar' \
  edu.boun.edgecloudsim.applications.tutorialN.MainApp \
  <config.properties> <edge_devices.xml> <applications.xml> <output_folder> <iteration>
```
Or use `run_scenarios.sh`/`runner.sh` in the same folder for batch sweeps. Results land
in `sim_results/tutorialN/iteN/`; per-tutorial Python/MATLAB plotting scripts live under
`scripts/tutorialN/python|matlab`.
