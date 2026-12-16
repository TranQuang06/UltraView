package vn.lancontrol.rendezvous;

import java.io.Serializable;
import java.rmi.Remote;
import java.rmi.RemoteException;

public interface RendezvousRemote extends Remote {
    String NAME = "LanControlRendezvousV1";

    enum Status { OK, BAD_REQUEST, NOT_FOUND, RATE_LIMIT, CAPACITY }

    record Registration(Status status, String code, String observedIp) implements Serializable {}

    record Lookup(Status status, String ip, int port, byte[] fingerprint, byte[] ticket) implements Serializable {}

    Registration register(int port, byte[] fingerprint, byte[] ticket) throws RemoteException;

    Lookup lookup(byte[] code) throws RemoteException;
}
