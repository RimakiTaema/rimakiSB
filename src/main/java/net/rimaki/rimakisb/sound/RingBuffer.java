package net.rimaki.rimakisb.sound;

public final class RingBuffer {
    private final short[] buffer;
    private int writePos = 0;
    private int readPos = 0;
    private int available = 0;
    private boolean endOfStream = false;

    public RingBuffer(int capacityFrames) {
        this.buffer = new short[capacityFrames];
    }

    public synchronized int write(short[] data, int offset, int length) {
        if (endOfStream) return 0;
        int toWrite = Math.min(length, buffer.length - available);
        if (toWrite == 0) return 0;
        int firstChunk = Math.min(toWrite, buffer.length - writePos);
        System.arraycopy(data, offset, buffer, writePos, firstChunk);
        if (firstChunk < toWrite) {
            System.arraycopy(data, offset + firstChunk, buffer, 0, toWrite - firstChunk);
        }
        writePos = (writePos + toWrite) % buffer.length;
        available += toWrite;
        notifyAll();
        return toWrite;
    }

    public synchronized int read(short[] dest, int offset, int length) throws InterruptedException {
        while (available < length && !endOfStream) {
            wait(10);
        }
        int toRead = Math.min(length, available);
        if (toRead == 0) return 0;
        int firstChunk = Math.min(toRead, buffer.length - readPos);
        System.arraycopy(buffer, readPos, dest, offset, firstChunk);
        if (firstChunk < toRead) {
            System.arraycopy(buffer, 0, dest, offset + firstChunk, toRead - firstChunk);
        }
        readPos = (readPos + toRead) % buffer.length;
        available -= toRead;
        notifyAll();
        return toRead;
    }

    public synchronized void markEndOfStream() {
        endOfStream = true;
        notifyAll();
    }

    public synchronized boolean isEndOfStream() {
        return endOfStream && available == 0;
    }

    public synchronized int available() {
        return available;
    }

    public synchronized void clear() {
        writePos = 0;
        readPos = 0;
        available = 0;
        endOfStream = false;
    }

    public int capacity() {
        return buffer.length;
    }
}