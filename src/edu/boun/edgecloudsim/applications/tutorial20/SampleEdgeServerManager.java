/*
 * Title:        EdgeCloudSim - Edge Server Manager
 * 
 * Description: 
 * SampleEdgeServerManager is responsible for creating datacenters, hosts (UAVs) and VMs.
 * It also provides the list of VMs running on the hosts.
 * This information is critical for the edge orchestrator.
 * Copied from tutorial17's SampleEdgeServerManager. Each UAV's service capability is
 * not read from edge_devices.xml here but computed by the configured
 * ServicePlacementPolicy (see default_config.properties' service_placement_policies)
 * and handed to the UAV when it is created.
 * ONAT: tutorial20's swarm has SEARCHER UAVs next to the workers (edge_devices.xml's <role>): a
 * searcher is placed by the mobility model (SearcherUAVMobility) at the start of the simulation, so
 * it gets no random offset from its datacenter here, and - since it serves no user and never has
 * a task - it is left out of the average VM utilization.
 * 
 * Licence:      GPL - http://www.gnu.org/copyleft/gpl.html
 * Copyright (c) 2017, Bogazici University, Istanbul, Turkey
 */

package edu.boun.edgecloudsim.applications.tutorial20;

import edu.boun.edgecloudsim.core.CloudletSchedulerSpaceShared_Custom;
import edu.boun.edgecloudsim.core.SimManager;
import edu.boun.edgecloudsim.core.SimSettings;
import edu.boun.edgecloudsim.edge_server.EdgeServerManager;
import edu.boun.edgecloudsim.edge_server.EdgeVM;
import edu.boun.edgecloudsim.edge_server.EdgeVmAllocationPolicy_Custom;
import edu.boun.edgecloudsim.edge_server.uav.ServicePlacementPolicy;
import edu.boun.edgecloudsim.edge_server.uav.UAV;
import edu.boun.edgecloudsim.utils.Location;
import edu.boun.edgecloudsim.utils.SimLogger;
import edu.boun.edgecloudsim.utils.SimUtils;
import org.cloudbus.cloudsim.*;
import org.cloudbus.cloudsim.core.CloudSim;
import org.cloudbus.cloudsim.provisioners.BwProvisionerSimple;
import org.cloudbus.cloudsim.provisioners.PeProvisionerSimple;
import org.cloudbus.cloudsim.provisioners.RamProvisionerSimple;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;

// Responsibilities:
// - Parse edge_devices.xml to instantiate Datacenters, Hosts (UAVs), and Edge VMs
// - Provide VM lists per host for orchestrator placement decisions
// - Expose aggregate and per-host utilization metrics (CPU %) used by heuristics
// Assumptions:
// - Bandwidth is evenly split among hosts / VMs using simple division (no dynamic sharing model)
// Extension points: override createVmList or createHosts for custom provisioning policies.

public class SampleEdgeServerManager extends EdgeServerManager{
	private int hostIdCounter; // globally unique incremental host id across all datacenters
	// ONAT: max random offset (m) applied to each host's starting position - see createHosts.
	private static final int HOST_POSITION_OFFSET_RANGE = 100;
	// ONAT: decides which services each UAV hosts (see createHosts)
	private final ServicePlacementPolicy servicePlacementPolicy;
	// ONAT: service_index values hosted by every UAV, indexed by host id - computed once
	// in startDatacenters() from servicePlacementPolicy
	private int[][] servicePlacement;

	public SampleEdgeServerManager(ServicePlacementPolicy servicePlacementPolicy) {
		this.servicePlacementPolicy = servicePlacementPolicy;
		hostIdCounter = 0; // reset for each simulation run
	}

	@Override
	public void initialize() {
	}

	@Override
	public VmAllocationPolicy getVmAllocationPolicy(List<? extends Host> hostList, int dataCenterIndex) {
		// Custom allocation policy governs initial VM placement / migration decisions
		return new EdgeVmAllocationPolicy_Custom(hostList,dataCenterIndex);
	}
	
	public void startDatacenters() throws Exception{
		// ONAT: host ids are assigned in datacenter-then-host document order (hostIdCounter),
		// so the placement for UAV id i is servicePlacement[i]
		servicePlacement = servicePlacementPolicy.place(SimSettings.getInstance().getNumOfEdgeHosts());
		// leading newline: SimManager has just printed "... is starting..." without ending the line
		SimLogger.printLine("\nService placement (" + servicePlacementPolicy.getPolicyName() + "): " + ServicePlacementPolicy.describe(servicePlacement));

		// Parse <datacenter> nodes and build each datacenter with its host list
		Document doc = SimSettings.getInstance().getEdgeDevicesDocument();
		NodeList datacenterList = doc.getElementsByTagName("datacenter");
		for (int i = 0; i < datacenterList.getLength(); i++) {
			Node datacenterNode = datacenterList.item(i);
			Element datacenterElement = (Element) datacenterNode;
			localDatacenters.add(createDatacenter(i, datacenterElement));
		}
	}

	public void createVmList(int brokerId){
		// Iterate datacenters -> hosts -> VMs defined in XML and instantiate EdgeVM objects
		// Bandwidth heuristic: total WLAN BW divided by (numHosts + numVMs) to cap per-VM share
		int hostCounter=0;
		int vmCounter=0;
		
		//Create VMs for each hosts
		Document doc = SimSettings.getInstance().getEdgeDevicesDocument();
		NodeList datacenterList = doc.getElementsByTagName("datacenter");
		for (int i = 0; i < datacenterList.getLength(); i++) {
			Node datacenterNode = datacenterList.item(i);
			Element datacenterElement = (Element) datacenterNode;
			NodeList hostNodeList = datacenterElement.getElementsByTagName("host");
			for (int j = 0; j < hostNodeList.getLength(); j++) {
				
				vmList.add(hostCounter, new ArrayList<EdgeVM>());
				
				Node hostNode = hostNodeList.item(j);
				Element hostElement = (Element) hostNode;
				NodeList vmNodeList = hostElement.getElementsByTagName("VM");
				for (int k = 0; k < vmNodeList.getLength(); k++) {
					Node vmNode = vmNodeList.item(k);					
					Element vmElement = (Element) vmNode;

					String vmm = vmElement.getAttribute("vmm");
					int numOfCores = Integer.parseInt(vmElement.getElementsByTagName("core").item(0).getTextContent());
					double mips = Double.parseDouble(vmElement.getElementsByTagName("mips").item(0).getTextContent());
					int ram = Integer.parseInt(vmElement.getElementsByTagName("ram").item(0).getTextContent());
					long storage = Long.parseLong(vmElement.getElementsByTagName("storage").item(0).getTextContent());
					long bandwidth = SimSettings.getInstance().getWlanBandwidth() / (hostNodeList.getLength()+vmNodeList.getLength());
					
					//VM Parameters		
					EdgeVM vm = new EdgeVM(vmCounter, brokerId, mips, numOfCores, ram, bandwidth, storage, vmm, new CloudletSchedulerSpaceShared_Custom());
					vmList.get(hostCounter).add(vm);
					vmCounter++;
				}

				hostCounter++;
			}
		}
	}
	
	public void terminateDatacenters(){
		// Gracefully shut down all local datacenters (cleanup in CloudSim)
		for (Datacenter datacenter : localDatacenters) {
			datacenter.shutdownEntity();
		}
	}

	// Average CPU utilization across the VMs of the UAVs that serve users (0..1) - a searcher's
	// VM never has a task, so counting it would only water the average down
	public double getAvgUtilization(){
		// Accumulate current scheduler utilization per VM at simulation clock time
		double totalUtilization = 0;
		double vmCounter = 0;
		
		// for each datacenter...
		for(int i= 0; i<localDatacenters.size(); i++) {
			List<? extends Host> list = localDatacenters.get(i).getHostList();
			// for each host...
			for (int j=0; j < list.size(); j++) {
				Host host = list.get(j);
				if (host instanceof UAV && ((UAV) host).isSearcher())
					continue;
				List<EdgeVM> vmArray = SimManager.getInstance().getEdgeServerManager().getVmList(host.getId());
				//for each vm...
				for(int vmIndex=0; vmIndex<vmArray.size(); vmIndex++){
					totalUtilization += getVmLoad(vmArray.get(vmIndex));
					vmCounter++;
				}
			}
		}
		return totalUtilization / vmCounter;
	}
	
	public double getAvgHostUtilization(int hostIndex){
		// Average utilization of a single host (mean of its VMs)
		double totalUtilization = 0;
		double vmCounter = 0;
		
		List<EdgeVM> vmArray = SimManager.getInstance().getEdgeServerManager().getVmList(hostIndex);
		//for each vm...
		for(int vmIndex=0; vmIndex<vmArray.size(); vmIndex++){
			totalUtilization += getVmLoad(vmArray.get(vmIndex));
			vmCounter++;
		}
		
		return totalUtilization / vmCounter;
	}

	// ONAT: getTotalUtilizationOfCpu() alone only reflects the single cloudlet
	// CloudletSchedulerSpaceShared is actively executing (each edge VM has 1 core, so
	// at most 1 task's declared share ever shows up there) - it silently ignores every
	// other task already admitted but still queued behind it, understating real load
	// under backlog. Adds the declared share of the waiting list too, same fix already
	// applied to UAVEdgeOrchestrator's least-loaded UAV choice (getWaitingListLoad) - otherwise
	// this metric could never approach 100% even while VMs are continuously saturated.
	private static double getVmLoad(EdgeVM vm){
		double load = vm.getCloudletScheduler().getTotalUtilizationOfCpu(CloudSim.clock());
		for (ResCloudlet rcl : vm.getCloudletScheduler().<ResCloudlet>getCloudletWaitingList()) {
			load += rcl.getCloudlet().getUtilizationOfCpu(CloudSim.clock());
		}
		return load;
	}

	private Datacenter createDatacenter(int index, Element datacenterElement) throws Exception{
		// Extract datacenter-level attributes + cost model from XML
		// Build host list first, then wrap into DatacenterCharacteristics
		String arch = datacenterElement.getAttribute("arch");
		String os = datacenterElement.getAttribute("os");
		String vmm = datacenterElement.getAttribute("vmm");
		double costPerBw = Double.parseDouble(datacenterElement.getElementsByTagName("costPerBw").item(0).getTextContent());
		double costPerSec = Double.parseDouble(datacenterElement.getElementsByTagName("costPerSec").item(0).getTextContent());
		double costPerMem = Double.parseDouble(datacenterElement.getElementsByTagName("costPerMem").item(0).getTextContent());
		double costPerStorage = Double.parseDouble(datacenterElement.getElementsByTagName("costPerStorage").item(0).getTextContent());
		
		List<UAV> hostList=createHosts(datacenterElement);
		
		String name = "Datacenter_" + index;
		double time_zone = 3.0;         // time zone this resource located
		LinkedList<Storage> storageList = new LinkedList<Storage>();	//we are not adding SAN devices by now

		// 5. Create a DatacenterCharacteristics object that stores the
		//    properties of a data center: architecture, OS, list of
		//    Machines, allocation policy: time- or space-shared, time zone
		//    and its price (G$/Pe time unit).
		DatacenterCharacteristics characteristics = new DatacenterCharacteristics(
				arch, os, vmm, hostList, time_zone, costPerSec, costPerMem, costPerStorage, costPerBw);


		// 6. Finally, we need to create a PowerDatacenter object.
		Datacenter datacenter = null;
	
		VmAllocationPolicy vm_policy = getVmAllocationPolicy(hostList,index);
		datacenter = new Datacenter(name, characteristics, vm_policy, storageList, 0);
		
		return datacenter;
	}
	
	private List<UAV> createHosts(Element datacenterElement){
		// Parse <host> nodes; each host defines core count, mips, ram, storage, bandwidth slice
		// Location metadata (attractiveness, coordinates, wlan_id) bound to each host for mobility mapping
		// Here are the steps needed to create a PowerDatacenter:
		// 1. We need to create a list to store one or more Machines
		List<UAV> hostList = new ArrayList<>();
		
		Element location = (Element)datacenterElement.getElementsByTagName("location").item(0);
		String attractiveness = location.getElementsByTagName("attractiveness").item(0).getTextContent();
		int wlan_id = Integer.parseInt(location.getElementsByTagName("wlan_id").item(0).getTextContent());
		int x_pos = Integer.parseInt(location.getElementsByTagName("x_pos").item(0).getTextContent());
		int y_pos = Integer.parseInt(location.getElementsByTagName("y_pos").item(0).getTextContent());
		int placeTypeIndex = Integer.parseInt(attractiveness);

		NodeList hostNodeList = datacenterElement.getElementsByTagName("host");
		for (int j = 0; j < hostNodeList.getLength(); j++) {
			Node hostNode = hostNodeList.item(j);
			
			Element hostElement = (Element) hostNode;
			int numOfCores = Integer.parseInt(hostElement.getElementsByTagName("core").item(0).getTextContent());
			double mips = Double.parseDouble(hostElement.getElementsByTagName("mips").item(0).getTextContent());
			int ram = Integer.parseInt(hostElement.getElementsByTagName("ram").item(0).getTextContent());
			long storage = Long.parseLong(hostElement.getElementsByTagName("storage").item(0).getTextContent());
			long bandwidth = SimSettings.getInstance().getWlanBandwidth() / hostNodeList.getLength();
			
			// 2. A Machine contains one or more PEs or CPUs/Cores. Therefore, should
			//    create a list to store these PEs before creating
			//    a Machine.
			List<Pe> peList = new ArrayList<Pe>();

			// 3. Create PEs and add these into the list.
			//for a quad-core machine, a list of 4 PEs is required:
			for(int i=0; i<numOfCores; i++){
				peList.add(new Pe(i, new PeProvisionerSimple(mips))); // need to store Pe id and MIPS Rating
			}
			
			//4. Create Hosts with its id and list of PEs and add them to the list of machines
			UAV host = new UAV(
					hostIdCounter,
					new RamProvisionerSimple(ram),
					new BwProvisionerSimple(bandwidth), //kbps
					storage,
					peList,
					new VmSchedulerSpaceShared(peList),
					servicePlacement[hostIdCounter]
				);
			
			// ONAT: jitter each worker within HOST_POSITION_OFFSET_RANGE so UAVs sharing a
			// datacenter don't start perfectly coincident - without this, K-means seeds
			// multiple cluster centers at the exact same point, so only one ever attracts
			// any devices and its co-located siblings sit frozen at the start corner for
			// the whole simulation. Mirrors DefaultEdgeServerManager's existing approach.
			// A searcher is not jittered: SearcherUAVMobility puts it on its circle at time 0.
			double angle = SimUtils.RNG.nextDouble() * 2 * Math.PI;
			double dist = host.isSearcher() ? 0 : SimUtils.RNG.nextDouble() * HOST_POSITION_OFFSET_RANGE;
			int hostX = x_pos + (int) Math.round(dist * Math.cos(angle));
			int hostY = y_pos + (int) Math.round(dist * Math.sin(angle));

			double westernBound = SimSettings.getInstance().getWesternBound();
			double easternBound = SimSettings.getInstance().getEasternBound();
			double southernBound = SimSettings.getInstance().getSouthernBound();
			double northernBound = SimSettings.getInstance().getNorthernBound();

			hostX = (int) Math.max(westernBound, Math.min(easternBound, hostX));
			hostY = (int) Math.max(southernBound, Math.min(northernBound, hostY));

			host.setPlace(new Location(placeTypeIndex, wlan_id, hostX, hostY));
			hostList.add(host);
			hostIdCounter++;
		}

		return hostList;
	}
}
