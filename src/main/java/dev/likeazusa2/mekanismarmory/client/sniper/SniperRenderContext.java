package dev.likeazusa2.mekanismarmory.client.sniper;

import java.util.ArrayDeque;
import java.util.Deque;

/** A render-call-local frame shared by the actual item mesh and both native hand targets. */
final class SniperRenderContext {
    private static final Deque<SniperAnimation.Frame> FRAMES = new ArrayDeque<>();
    private SniperRenderContext() { }
    static void push(SniperAnimation.Frame frame) { FRAMES.push(frame); }
    static void pop() { FRAMES.pop(); }
    static SniperAnimation.Frame current() { return FRAMES.peek(); }
}
