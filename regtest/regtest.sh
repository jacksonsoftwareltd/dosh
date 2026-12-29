#!/usr/bin/env bash
# Manages Dosh's local regtest network (see docker-compose.yml). Run ./regtest.sh for help.
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DATA="$DIR/data"
CASHU_DIR="$DATA/cashu"
MINT_URL="http://127.0.0.1:8085"
APP_ID="${APP_ID:-uk.co.jacksonsoftware.dosh.regtest}"
CDK_CLI="${CDK_CLI:-cdk-cli}"
ADB="${ADB:-adb}"

dc() { docker compose --progress quiet -f "$DIR/docker-compose.yml" "$@"; }
die() { echo "Error: $*" >&2; exit 1; }
bcli() { dc exec -T bitcoind bitcoin-cli -regtest -rpcuser=second -rpcpassword=ark -rpcwallet=dev-wallet "$@"; }
lncli() { dc exec -T lnd lncli --network=regtest "$@"; }
cln() { dc exec -T cln lightning-cli --regtest "$@"; }
bark() {
    if [[ -t 0 && -t 1 ]]; then dc run --rm bark bark "$@"; else dc run --rm -T bark bark "$@"; fi
}
cashu() {
    command -v "$CDK_CLI" >/dev/null || die "cdk-cli not found. Install the v0.18.2 binary from https://github.com/cashubtc/cdk/releases (or set CDK_CLI)."
    mkdir -p "$CASHU_DIR"
    "$CDK_CLI" -n -w "$CASHU_DIR" "$@"
}

usage() {
    cat <<EOF
Usage: ./regtest.sh <command> [args]

Network
  up                    Start the network
  setup                 One-time setup after the first 'up': mine coins, fund the Ark server,
                        open a Lightning channel, and fund the payer's Bark and Cashu wallets
  status                Show containers and memory use
  stop                  Stop the network (keeps all data)
  down                  Delete the network and ALL regtest data (asks first)
  mine [blocks]         Mine blocks (default 1)
  send-onchain <address> <btc>
                        Send from Bitcoin Core and mine a block

Phone (USB)
  adb-reverse           Let the phone reach the Ark server, Esplora and mint
  pay-ecash <sats>      Pay the open charge with Cashu ecash, as if tapped over NFC
                        (debug builds; APP_ID=$APP_ID)

Payer wallets
  bark <args>           Payer's Bark wallet, e.g. 'bark balance', 'bark send <dest> "500 sats"'
  pay-invoice <bolt11>  Pay a Lightning invoice from the payer's Bark wallet
  cashu <args>          Payer's Cashu wallet (cdk-cli), e.g. 'cashu balance'
  fund-cashu <sats>     Mint ecash at the regtest mint, paid over Lightning from Bark
  melt <bolt11>         Pay a Lightning invoice with the payer's ecash

Nodes
  bcli <args>           bitcoin-cli (dev-wallet)
  lncli <args>          LND (the mint's Lightning node)
  cln <args>            CLN (the Ark server's Lightning node)
  logs <service>        Follow a service's logs (e.g. mintd, captaind)
EOF
}

mine() {
    local address
    address=$(bcli getnewaddress)
    bcli generatetoaddress "${1:-1}" "$address" >/dev/null
}

wait_for() {
    local what="$1" tries="$2"; shift 2
    for _ in $(seq 1 "$tries"); do
        "$@" >/dev/null 2>&1 && return 0
        sleep 2
    done
    die "timed out waiting for $what"
}

lnd_synced() { lncli getinfo | jq -e '.synced_to_chain' ; }
channel_active() { lncli listchannels | jq -e '[.channels[] | select(.active)] | length > 0' ; }
connect_lnd() {
    local lnd_pk
    lnd_pk=$(lncli getinfo | jq -er .identity_pubkey) || return 1
    cln connect "$lnd_pk@lnd:9735" >/dev/null
}

fund_cashu() {
    local sats="$1" log="$DATA/fund-cashu.log" invoice=""
    mkdir -p "$DATA"
    cashu mint "$MINT_URL" "$sats" --wait-duration 60 >"$log" 2>&1 &
    local pid=$!
    for _ in $(seq 1 20); do
        invoice=$(grep -oE "lnbcrt[0-9a-z]+" "$log" | head -1 || true)
        [[ -n "$invoice" ]] && break
        sleep 0.5
    done
    [[ -n "$invoice" ]] || { kill "$pid" 2>/dev/null || true; cat "$log" >&2; die "the mint gave no invoice"; }
    bark lightning pay invoice "$invoice" >/dev/null 2>&1 || true
    wait "$pid" || { cat "$log" >&2; die "minting failed"; }
    grep -E "^Minted" "$log" || true
}

setup() {
    [[ -f "$DATA/.setup-done" ]] && die "already set up. Use 'down' then 'up' to start again."
    mkdir -p "$DATA"
    wait_for "bitcoind" 30 dc exec -T bitcoind bitcoin-cli -regtest -rpcuser=second -rpcpassword=ark getblockchaininfo
    dc exec -T bitcoind bitcoin-cli -regtest -rpcuser=second -rpcpassword=ark createwallet dev-wallet >/dev/null 2>&1 \
        || dc exec -T bitcoind bitcoin-cli -regtest -rpcuser=second -rpcpassword=ark loadwallet dev-wallet >/dev/null 2>&1 || true
    echo "Mining 150 blocks..."
    mine 150

    echo "Funding the Ark server..."
    local aspd
    wait_for "captaind" 30 sh -c "docker compose -f '$DIR/docker-compose.yml' exec -T captaind captaind rpc wallet 2>/dev/null | grep -q address"
    aspd=$(dc exec -T captaind captaind rpc wallet 2>/dev/null | grep -A 100 '^{' | jq -r '.rounds.address')
    bcli sendtoaddress "$aspd" 5 >/dev/null
    mine 1

    echo "Opening a Lightning channel between the mint (LND) and the Ark server (CLN)..."
    wait_for "LND" 60 lnd_synced
    bcli sendtoaddress "$(lncli newaddress p2tr | jq -r .address)" 1 >/dev/null
    mine 6
    wait_for "LND to sync" 60 lnd_synced
    local cln_pk
    cln_pk=$(cln getinfo | jq -r .id)
    connect_lnd
    wait_for "LND funds" 30 sh -c "docker compose -f '$DIR/docker-compose.yml' exec -T lnd lncli --network=regtest walletbalance | jq -e '.confirmed_balance != \"0\"'"
    lncli openchannel --node_key "$cln_pk" --local_amt 5000000 --push_amt 2500000 >/dev/null
    mine 10
    wait_for "the channel" 60 channel_active

    echo "Creating the payer's Bark wallet..."
    bark create --regtest --ark http://captaind:3535 --bitcoind http://bitcoind:18443 \
        --bitcoind-user second --bitcoind-pass ark --force >/dev/null 2>&1
    bcli sendtoaddress "$(bark onchain address 2>/dev/null | jq -r .address)" 0.1 >/dev/null
    mine 1
    bark board "1000000 sats" >/dev/null 2>&1
    mine 6
    wait_for "boarded funds" 30 sh -c "docker compose -f '$DIR/docker-compose.yml' run --rm -T bark bark balance 2>/dev/null | jq -e '.spendable_sat > 0'"

    echo "Funding the payer's Cashu wallet..."
    fund_cashu 50000

    touch "$DATA/.setup-done"
    echo "Done. Payer balances:"
    bark balance 2>/dev/null | jq -c '{ark_sat: .spendable_sat}'
    cashu balance | tail -1
}

pay_ecash() {
    local sats="$1" token
    token=$(cashu send --mint-url "$MINT_URL" -a "$sats" --include-fee 2>&1 | grep -oE "cashu[AB][A-Za-z0-9_=-]+" | head -1 || true)
    [[ -n "$token" ]] || die "could not create a token (check 'cashu balance')"
    "$ADB" shell am broadcast -n "$APP_ID/uk.co.jacksonsoftware.dosh.debug.NfcWriteReceiver" --es payload "$token" >/dev/null
    echo "Sent a ${#token}-character token for $sats sats to $APP_ID"
}

cmd="${1:-}"
[[ -n "$cmd" ]] || { usage; exit 1; }
shift

case "$cmd" in
    up)
        dc up -d
        # bitcoind doesn't reload the dev wallet after a restart.
        if [[ -f "$DATA/.setup-done" ]]; then
            wait_for "bitcoind" 30 dc exec -T bitcoind bitcoin-cli -regtest -rpcuser=second -rpcpassword=ark getblockchaininfo
            bcli getwalletinfo >/dev/null 2>&1 || dc exec -T bitcoind bitcoin-cli -regtest -rpcuser=second -rpcpassword=ark loadwallet dev-wallet >/dev/null
            tip_time=$(bcli getblockchaininfo | jq -er .time)
            if (( $(date +%s) - tip_time > 7200 )); then
                echo "Mining one block to bring the regtest tip up to date for LND..."
                mine 1
            fi
            wait_for "LND to sync" 60 lnd_synced
            if ! channel_active >/dev/null; then
                wait_for "CLN to reconnect to LND" 30 connect_lnd
                wait_for "the channel" 30 channel_active
            fi
        fi
        dc ps --format "{{.Service}}\t{{.Status}}" ;;
    setup) setup ;;
    status)
        dc ps --format "{{.Service}}\t{{.Status}}"
        docker stats --no-stream --format "{{.Name}}\t{{.MemUsage}}" | grep dosh-regtest || true
        free -m | awk 'NR==2 {print "Memory available: " $7 " MB"}'
        ;;
    stop) dc stop ;;
    down)
        read -r -p "Delete the regtest network and all its data, including the payer wallets? [y/N] " answer
        [[ "$answer" == [yY] ]] || exit 1
        dc --profile tools down --volumes
        rm -rf "$DATA"
        ;;
    mine) mine "${1:-1}"; echo "Height: $(bcli getblockcount)" ;;
    send-onchain) [[ $# -eq 2 ]] || die "usage: send-onchain <address> <btc>"; bcli sendtoaddress "$1" "$2"; mine 1 ;;
    adb-reverse) for port in 3535 3002 8085; do "$ADB" reverse "tcp:$port" "tcp:$port" >/dev/null; done; "$ADB" reverse --list ;;
    pay-ecash) [[ $# -eq 1 ]] || die "usage: pay-ecash <sats>"; pay_ecash "$1" ;;
    bark) bark "$@" ;;
    pay-invoice) [[ $# -eq 1 ]] || die "usage: pay-invoice <bolt11>"; bark lightning pay invoice "$1" ;;
    cashu) cashu "$@" ;;
    fund-cashu) [[ $# -eq 1 ]] || die "usage: fund-cashu <sats>"; fund_cashu "$1" ;;
    melt) [[ $# -eq 1 ]] || die "usage: melt <bolt11>"; cashu melt --mint-url "$MINT_URL" --invoice "$1" ;;
    bcli) bcli "$@" ;;
    lncli) lncli "$@" ;;
    cln) cln "$@" ;;
    logs) dc logs -f --tail 50 "$@" ;;
    *) usage; exit 1 ;;
esac
