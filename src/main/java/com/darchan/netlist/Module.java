package com.darchan.netlist;

import com.darchan.netlist.json.JsonValue;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * A module definition: its interface (ports) and its contents (nets and instances). Ports are nets of the module
 * too, so a connection inside the module may name a port or a net.
 *
 * @param name      identifier, unique in the netlist, not a primitive name
 * @param ports     interface, in document order
 * @param nets      internal nets, in document order
 * @param instances parts, in document order
 * @param meta      free-form data for tools; ignored by simulators, kept on round trip
 */
public record Module(String name, List<Port> ports, List<Net> nets, List<Instance> instances, JsonValue.Obj meta) {

    public Module {
        Objects.requireNonNull(name, "name");
        ports = List.copyOf(ports);
        nets = List.copyOf(nets);
        instances = List.copyOf(instances);
        meta = meta == null ? JsonValue.Obj.EMPTY : meta;
    }

    public Module(String name, List<Port> ports, List<Net> nets, List<Instance> instances) {
        this(name, ports, nets, instances, JsonValue.Obj.EMPTY);
    }

    public Optional<Port> port(String portName) {
        return ports.stream().filter(p -> p.name().equals(portName)).findFirst();
    }

    public Optional<Net> net(String netName) {
        return nets.stream().filter(n -> n.name().equals(netName)).findFirst();
    }

    public Optional<Instance> instance(String instanceName) {
        return instances.stream().filter(i -> i.name().equals(instanceName)).findFirst();
    }

    /**
     * The width of a port or net (the first declaration if the name is declared twice).
     *
     * @return empty if no port or net has this name
     */
    public Optional<Integer> widthOf(String signalName) {
        Optional<Port> p = port(signalName);
        if (p.isPresent()) {
            return Optional.of(p.get().width());
        }
        return net(signalName).map(Net::width);
    }

    /** the types placed in this module (primitive and module names), each once, in order of first use */
    public Set<String> partTypes() {
        Set<String> types = new LinkedHashSet<>();
        for (Instance i : instances) {
            types.add(i.type());
        }
        return types;
    }
}
