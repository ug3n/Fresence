package app.fresence.client.refresh

import app.fresence.client.catalog.ADSB_FI_CALLSIGN
import app.fresence.client.catalog.IQAIR_NEAREST_CITY

class RefreshSetup(val iqairUrl: String = IQAIR_NEAREST_CITY, val adsbUrl: String = ADSB_FI_CALLSIGN)
