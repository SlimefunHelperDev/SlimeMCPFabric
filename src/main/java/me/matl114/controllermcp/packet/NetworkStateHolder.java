package me.matl114.controllermcp.packet;

import net.minecraft.network.state.NetworkState;

/** Implemented by the encoder/decoder mixins: the handler's current protocol state. */
public interface NetworkStateHolder {
    NetworkState<?> controllermcp$state();
}
