'use strict';

const os = require('os');

const VIRTUAL_IFACE_PATTERN = /(docker|br-|veth|vmnet|vbox|virtual|utun|tun|tap|tailscale|wg\d*|wsl|hyper-v|virbr|lo\d*|hamachi|zerotier)/i;

function scoreInterface(name, address) {
  let score = 0;
  if (address.startsWith('192.168.')) {
    score += 100;
  } else if (address.startsWith('10.')) {
    score += 80;
  } else if (/^172\.(1[6-9]|2\d|3[01])\./.test(address)) {
    score += 60;
  } else {
    score += 20;
  }

  if (/(wi-?fi|wlan|en0|wlp|wireless)/i.test(name)) {
    score += 25;
  } else if (/(eth|enp|eno|ethernet|lan)/i.test(name)) {
    score += 15;
  }

  if (VIRTUAL_IFACE_PATTERN.test(name)) {
    score -= 90;
  }

  return score;
}

/**
 * Returns available non-internal IPv4 interfaces sorted by LAN likelihood.
 */
function getLanInterfaces() {
  const nets = os.networkInterfaces();
  const list = [];

  for (const [name, entries] of Object.entries(nets)) {
    if (!entries) continue;
    for (const entry of entries) {
      const isIPv4 = entry.family === 'IPv4' || entry.family === 4;
      if (!isIPv4 || entry.internal) continue;
      if (entry.address.startsWith('169.254.')) continue; // link-local APIPA
      list.push({
        name,
        address: entry.address,
        netmask: entry.netmask || '',
        priority: scoreInterface(name, entry.address),
      });
    }
  }

  list.sort((a, b) => b.priority - a.priority || a.address.localeCompare(b.address));
  return list;
}

function getPrimaryLanIp(preferredHost) {
  const interfaces = getLanInterfaces();
  if (preferredHost && interfaces.some((i) => i.address === preferredHost)) {
    return preferredHost;
  }
  if (interfaces.length > 0) {
    return interfaces[0].address;
  }
  return '127.0.0.1';
}

module.exports = {
  getLanInterfaces,
  getPrimaryLanIp,
};
