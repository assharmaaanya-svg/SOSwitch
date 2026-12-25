"""Reproduce reviewer scenarios A-G on the v1 reference."""
import math, json
from imu_reference import run, G0, NS, ImuPipeline
RMAX = 8 * G0
DT = 20_000_000
def grid(a, b, dt=DT):
    t = a; out = []
    while t < b:
        out.append(t); t += dt
    return out
flat = lambda t: (t, 0.0, 0.0, G0)
def summ(p):
    return [(e.kind, e.candidate_id, e.t_event_ns/NS, e.t_emit_ns/NS, e.value,
             e.features.get('f_valid'), e.features.get('f_still'), e.features.get('block_classes'),
             e.features.get('m_peak_g'), e.features.get('T_ff_s'), e.features.get('d_drop'), e.features.get('m_min_pre_g')) for e in p.events]
imp = lambda t: (t, 0.0, 0.0, 3.0*G0) if t == 5*NS else flat(t)
# A
s = [imp(t) for t in grid(0, 30*NS) if not (9_760_000_000 < t < 10_240_000_000)]
print("A", summ(run(s, RMAX, end_tick_ns=31*NS)))
# B
s = []
for t in grid(0, 30*NS):
    if t == 5*NS: s.append((t,0,0,3*G0))
    elif t >= 5_500_000_000: s.append((t,0,0,RMAX))
    else: s.append(flat(t))
print("B", summ(run(s, RMAX, end_tick_ns=31*NS)))
# C
pk = {5*NS:3.0, 12*NS:7.0}
s = [((t,0,0,pk[t]*G0) if t in pk else flat(t)) for t in grid(0, 40*NS)]
print("C", summ(run(s, RMAX, end_tick_ns=41*NS)))
# D
s = [((t,0,0,3*G0) if t == 0 else flat(t)) for t in grid(0, 30*NS)]
print("D", summ(run(s, RMAX, end_tick_ns=31*NS)))
# D2: stream starts mid-free-fall at 4.8 s
s = []
for t in grid(4_800_000_000, 35*NS):
    if t < 5*NS: s.append((t,0,0,0.2))
    elif t == 5*NS: s.append((t,0,0,3*G0))
    else: s.append(flat(t))
print("D2", summ(run(s, RMAX, end_tick_ns=36*NS)))
# E
s = [imp(t) for t in grid(0, 8*NS)]
p = ImuPipeline(RMAX); 
for x in s: p.push(*x)
p.tick(40*NS)
print("E", summ(p))
# F
s = []
for t in grid(0, 30*NS):
    ts = t/NS
    if t == 5*NS: s.append((t,0,0,3*G0))
    elif ts > 5.0:
        th = 1.0*(ts-5.0)
        s.append((t, G0*math.sin(th), 0.0, G0*math.cos(th)))
    else: s.append(flat(t))
print("F", summ(run(s, RMAX, end_tick_ns=31*NS)))
# G: batch 12.0-14.0 delivered late after a tick at 14.5
p = ImuPipeline(RMAX)
for t in grid(0, 12*NS): p.push(*imp(t))
p.tick(14_500_000_000)
for t in grid(12*NS, 30*NS): p.push(*imp(t))
p.tick(31*NS)
print("G", p.counts, summ(p))
