/*
 * Title:        EdgeCloudSim - Scenario Factory
 * 
 * Description:  Sample scenario factory providing the default
 *               instances of required abstract classes
 * 
 * Licence:      GPL - http://www.gnu.org/copyleft/gpl.html
 * Copyright (c) 2017, Bogazici University, Istanbul, Turkey
 */

package edu.boun.edgecloudsim.applications.tutorial20;

import edu.boun.edgecloudsim.applications.tutorial6.SampleMobilityModel;
import edu.boun.edgecloudsim.cloud_server.CloudServerManager;
import edu.boun.edgecloudsim.cloud_server.DefaultCloudServerManager;
import edu.boun.edgecloudsim.core.ScenarioFactory;
import edu.boun.edgecloudsim.core.SimSettings;
import edu.boun.edgecloudsim.edge_client.DefaultMobileDeviceManager;
import edu.boun.edgecloudsim.edge_client.MobileDeviceManager;
import edu.boun.edgecloudsim.edge_client.mobile_processing_unit.DefaultMobileServerManager;
import edu.boun.edgecloudsim.edge_client.mobile_processing_unit.MobileServerManager;
import edu.boun.edgecloudsim.edge_orchestrator.EdgeOrchestrator;
import edu.boun.edgecloudsim.edge_orchestrator.uav.UAVEdgeOrchestrator;
import edu.boun.edgecloudsim.edge_server.EdgeServerManager;
import edu.boun.edgecloudsim.edge_server.uav.ServicePlacementPolicy;
import edu.boun.edgecloudsim.mobility.MobilityModel;
import edu.boun.edgecloudsim.mobility.uav.SwarmUAVMobility;
import edu.boun.edgecloudsim.mobility.uav.UAVMobilityModel;
import edu.boun.edgecloudsim.network.NetworkModel;
import edu.boun.edgecloudsim.network.uav.UAVNetworkModel;
import edu.boun.edgecloudsim.task_generator.IdleActiveLoadGenerator;
import edu.boun.edgecloudsim.task_generator.LoadGeneratorModel;

/**
 * Scenario factory for tutorial20: tutorial17's scenario (random-walk users, 4 applications of 4
 * services, services placed on the UAVs by a {@link ServicePlacementPolicy}) with a swarm of
 * searcher UAVs and compute UAVs, moved by {@link SwarmUAVMobility}: the searchers fly circles, the
 * compute UAVs move by the compute policy (LOCAL_FORCE) knowing only the compute UAVs they can talk to.
 */
public class SampleScenarioFactory implements ScenarioFactory {
	private final int numOfMobileDevices;
	private final double simulationTime;
	private final String simScenario;
	private final String uavMobilityOption;
	private final String servicePlacementPolicy;
	
	SampleScenarioFactory(int _numOfMobileDevices,
						  double _simulationTime,
						  String _simScenario,
						  String _uavMobilityOption,
						  String _servicePlacementPolicy){
		numOfMobileDevices = _numOfMobileDevices;
		simulationTime = _simulationTime;
		simScenario = _simScenario;
		uavMobilityOption = _uavMobilityOption;
		servicePlacementPolicy = _servicePlacementPolicy;
	}
	
	/**
	 * Creates load generator model for task generation patterns.
	 * @return IdleActiveLoadGenerator: the users' own requests, drawn from applications.xml
	 */
	@Override
	public LoadGeneratorModel getLoadGeneratorModel() {
		return new IdleActiveLoadGenerator(numOfMobileDevices, simulationTime, simScenario);
	}

	/**
	 * Creates edge orchestrator for task offloading decisions.
	 * @return UAVEdgeOrchestrator, whose admission check also rejects a UAV that doesn't
	 * host the task's app (see ServicePlacementPolicy) - which is every searcher
	 */
	@Override
	public EdgeOrchestrator getEdgeOrchestrator() {
		return new UAVEdgeOrchestrator();
	}

	/**
	 * Creates mobility model for device movement patterns.
	 * @return tutorial6's SampleMobilityModel: a plain random walk
	 */
	@Override
	public MobilityModel getMobilityModel() {
		return new SampleMobilityModel(numOfMobileDevices, simulationTime);
	}

	/**
	 * Creates network model for communication delay simulation.
	 * @return UAVNetworkModel (distance-dependent WLAN bandwidth, out of range = rejected)
	 */
	@Override
	public NetworkModel getNetworkModel() {
		return new UAVNetworkModel(numOfMobileDevices, simScenario);
	}

	/**
	 * Creates edge server manager for managing edge computing resources.
	 * @return SampleEdgeServerManager, which builds UAV hosts and gives each worker the
	 * services chosen by the service placement policy
	 */
	@Override
	public EdgeServerManager getEdgeServerManager() {
		return new SampleEdgeServerManager(new ServicePlacementPolicy(servicePlacementPolicy));
	}

	/**
	 * Creates the UAV mobility model.
	 * @return SwarmUAVMobility running the swept searcher policy and the configured compute UAV policy
	 */
	@Override
	public UAVMobilityModel getEdgeMobilityModel() {
		return new SwarmUAVMobility(uavMobilityOption, SimSettings.getInstance().getComputeUavMobilityPolicy());
	}

	/**
	 * Creates cloud server manager for managing cloud computing resources.
	 * @return DefaultCloudServerManager for standard cloud server operations
	 */
	@Override
	public CloudServerManager getCloudServerManager() {
		return new DefaultCloudServerManager();
	}
	
	/**
	 * Creates mobile device manager for handling mobile device operations.
	 * @return DefaultMobileDeviceManager for standard mobile device management
	 * @throws Exception if mobile device manager creation fails
	 */
	@Override
	public MobileDeviceManager getMobileDeviceManager() throws Exception {
		return new DefaultMobileDeviceManager();
	}

	/**
	 * Creates mobile server manager for mobile device processing units.
	 * @return DefaultMobileServerManager for standard mobile device operations
	 */
	@Override
	public MobileServerManager getMobileServerManager() {
		return new DefaultMobileServerManager();
	}
}
