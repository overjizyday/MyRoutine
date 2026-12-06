"""Offline Korean lunar calendar, month lengths derived from korean-lunar-calendar 0.3.1 (MIT).
See LUNAR_LICENSE.txt. Korean calendar data: 1970 through supported dates of 2050.
Normal dates use normal months; leap-only dates skip years without that leap month.
A missing day 30 is observed on day 29. No prediction beyond the source table.
"""
import base64, struct
from datetime import date, timedelta

_DATA=base64.b64decode("ACQLWQABhwuyBQMHB1IABGkHJQAFywsrBAdLCksACK0JqwgKLQKtAAuPBWsADPIVqQYOcg2pAA/VDZIAETcNlQQStw0lABQZDk0KFZkKVgAW+wK2ABhdCu0GGd4G1AAbQA2pAByjDtIFHiMOkgAfhQ0mACDnBS4DImYKVwAjyQm2CCVJC1oAJqwG1AAoDgdpBSmOB0kAKvAGkwAsUgqXBC3SBSsALzQKWwAwlwquAjIXA2oAM3kN1Qc0+gukADZcC0kAN74NUwU5PgqVADqgBS0APAIVLQM9ggqtAD7lC6oJQGUF0gBBxw2lAEMqDqoFRKoNSgBGDAqVAEduCp0ESO4FVgBKUAq1AEuzCtYCTTMG0gBOlQdlBlAVDqUAUXgOSgBS2gZWBVRZDJsAVbwFWgBXHgVtA1ieC2kAWgEPUgtbgQdSAFzjCyUAXkUbCwZfxQpLAGEnBKsAYokCuwVkCQVtAGVsC2kAZs8NqgJoTw2SAGmxDqUHazENJQBskwpNAG31Gk0Fb3UCtgBw1wW1AHI6FtED")
_YEARS=list(struct.iter_unpack(">HHB",_DATA))
def lunar_date(year,month,day,leap=False):
    if not 1970<=year<=2050 or not 1<=month<=12 or not 1<=day<=30:return None
    if year==2050 and (month,day)>(11,18):return None
    offset,mask,leap_month=_YEARS[year-1970]
    if leap and leap_month!=month:return None
    days=lambda m:29+((mask>>(m-1))&1)
    leap_length=29+((mask>>12)&1)
    offset+=sum(days(m) for m in range(1,month))
    if leap_month and (leap_month<month or leap):offset+=leap_length if leap_month<month else days(month)
    limit=leap_length if leap else days(month)
    return date(1970,1,1)+timedelta(days=offset+min(day,limit)-1)

def lunar_occurrences(anchor,month,day,leap,first,last):
    out=[]
    for y in range(max(1970,first),min(2050,last)+1):
        d=lunar_date(y,month,day,leap)
        if d is not None and d>=anchor:out.append(d)
    return sorted(out)
