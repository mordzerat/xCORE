package data.missions.xcorecarriers2000;

import com.fs.starfarer.api.mission.MissionDefinitionAPI;
import com.fs.starfarer.api.mission.MissionDefinitionPlugin;

public class MissionDefinition implements MissionDefinitionPlugin {
    public void defineMission(MissionDefinitionAPI api) {
        xcore.benchmark.CarrierBenchmark.define(api, 2000);
    }
}
